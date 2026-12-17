#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <pthread.h>
#include <android/log.h>
#include <libusb.h>

#define TAG "DSBridge"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR,TAG,__VA_ARGS__)
#define VID 0x054c
#define PID 0x0ce6
#define IF_AUDIO 1
#define IF_HID 3
#define EP_AUDIO 0x01
#define EP_HID_IN 0x84
#define EP_HID_OUT 0x03
#define FRAMES 48
#define PACKET_BYTES 384
#define QUEUE_CAP 96
#define POOL 8

typedef struct { struct libusb_transfer *x; unsigned char *buf; int active; } slot_t;
static libusb_context *ctx;
static libusb_device_handle *dev;
static pthread_t event_thread;
static pthread_mutex_t lock=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t cond=PTHREAD_COND_INITIALIZER;
static slot_t slots[POOL];
static unsigned char queue[QUEUE_CAP][PACKET_BYTES];
static unsigned int rd,wr,count;
static int running,thread_started,volume=48,last_error;

static int hid_volume(void) {
    unsigned char r[48]={0}; int n=0;
    r[0]=0x02; r[1]=0xB0; r[2]=0; r[5]=(unsigned char)(volume&0x7f);
    r[6]=0; r[8]=0; r[9]=0;
    int rc=libusb_interrupt_transfer(dev,EP_HID_OUT,r,sizeof(r),&n,1000);
    return rc?rc:(n==48?0:LIBUSB_ERROR_IO);
}
static void LIBUSB_CALL done(struct libusb_transfer *t) {
    slot_t *s=(slot_t*)t->user_data;
    pthread_mutex_lock(&lock);
    s->active=0;
    if(t->status!=LIBUSB_TRANSFER_COMPLETED && t->status!=LIBUSB_TRANSFER_CANCELLED) {
        last_error=LIBUSB_ERROR_IO; running=0;
    } else if(t->status==LIBUSB_TRANSFER_COMPLETED) {
        if(t->iso_packet_desc[0].actual_length!=PACKET_BYTES) {
            last_error=LIBUSB_ERROR_IO; running=0;
        } else if(running) {
            if(count) { memcpy(s->buf,queue[rd],PACKET_BYTES); rd=(rd+1)%QUEUE_CAP; count--; }
            else memset(s->buf,0,PACKET_BYTES);
            libusb_submit_transfer(t);
            if(t->status==LIBUSB_TRANSFER_COMPLETED) s->active=1;
        }
    }
    pthread_cond_broadcast(&cond);
    pthread_mutex_unlock(&lock);
}
static void *events(void *unused) {
    (void)unused;
    while(1) {
        pthread_mutex_lock(&lock); int go=running; pthread_mutex_unlock(&lock);
        if(!go) break;
        struct timeval tv={0,2000};
        int rc=libusb_handle_events_timeout(ctx,&tv);
        if(rc && rc!=LIBUSB_ERROR_INTERRUPTED) {
            pthread_mutex_lock(&lock); last_error=rc; running=0; pthread_cond_broadcast(&cond); pthread_mutex_unlock(&lock);
            break;
        }
    }
    for(int i=0;i<POOL;i++) if(slots[i].active) libusb_cancel_transfer(slots[i].x);
    for(;;) {
        int pending=0;
        pthread_mutex_lock(&lock);
        for(int i=0;i<POOL;i++) if(slots[i].active) pending=1;
        pthread_mutex_unlock(&lock);
        if(!pending) break;
        struct timeval tv={0,10000}; libusb_handle_events_timeout(ctx,&tv);
    }
    return NULL;
}
static void cleanup_pool(void) {
    for(int i=0;i<POOL;i++) { if(slots[i].x) libusb_free_transfer(slots[i].x); free(slots[i].buf); memset(&slots[i],0,sizeof(slots[i])); }
}
JNIEXPORT jint JNICALL Java_com_example_dualsensebridge_AudioBridgeService_nativeStart(JNIEnv *e,jobject o,jint fd,jint v) {
    (void)e;(void)o;
    if(dev) return LIBUSB_ERROR_BUSY;
    volume=v<0?0:(v>127?127:v); rd=wr=count=0; last_error=0; running=0;
    int rc=libusb_set_option(NULL,LIBUSB_OPTION_NO_DEVICE_DISCOVERY,NULL); if(rc) return rc;
    rc=libusb_init(&ctx); if(rc) {ctx=NULL;return rc;}
    rc=libusb_wrap_sys_device(ctx,(intptr_t)fd,&dev);
    if(rc) goto fail;
    libusb_set_auto_detach_kernel_driver(dev,1);
    rc=libusb_claim_interface(dev,IF_AUDIO); if(rc) goto fail;
    rc=libusb_set_interface_alt_setting(dev,IF_AUDIO,1); if(rc) goto fail_audio;
    rc=libusb_claim_interface(dev,IF_HID); if(rc) goto fail_audio;
    rc=hid_volume(); if(rc) goto fail_hid;
    unsigned char in[64]; int got=0;
    rc=libusb_interrupt_transfer(dev,EP_HID_IN,in,64,&got,100);
    if(!rc && got>54) LOGE("P2 status byte54=%02x",in[54]);
    for(int i=0;i<POOL;i++) {
        slots[i].x=libusb_alloc_transfer(1); slots[i].buf=calloc(1,PACKET_BYTES);
        if(!slots[i].x||!slots[i].buf) {rc=LIBUSB_ERROR_NO_MEM;cleanup_pool();goto fail_hid;}
        libusb_fill_iso_transfer(slots[i].x,dev,EP_AUDIO,slots[i].buf,PACKET_BYTES,1,done,&slots[i],0);
        libusb_set_iso_packet_lengths(slots[i].x,PACKET_BYTES);
    }
    pthread_mutex_lock(&lock); running=1; pthread_mutex_unlock(&lock);
    for(int i=0;i<POOL;i++) {
        rc=libusb_submit_transfer(slots[i].x);
        if(rc) {pthread_mutex_lock(&lock);running=0;pthread_mutex_unlock(&lock);cleanup_pool();goto fail_hid;}
        slots[i].active=1;
    }
    rc=pthread_create(&event_thread,NULL,events,NULL);
    if(rc) {pthread_mutex_lock(&lock);running=0;pthread_mutex_unlock(&lock);cleanup_pool();rc=LIBUSB_ERROR_OTHER;goto fail_hid;}
    thread_started=1; return 0;
fail_hid: libusb_release_interface(dev,IF_HID);
fail_audio: libusb_set_interface_alt_setting(dev,IF_AUDIO,0); libusb_release_interface(dev,IF_AUDIO);
fail: if(dev){libusb_close(dev);dev=NULL;} if(ctx){libusb_exit(ctx);ctx=NULL;} return rc;
}
JNIEXPORT jint JNICALL Java_com_example_dualsensebridge_AudioBridgeService_nativeSetVolume(JNIEnv *e,jobject o,jint v) {
    (void)e;(void)o; volume=v<0?0:(v>127?127:v); return dev?hid_volume():LIBUSB_ERROR_NO_DEVICE;
}
JNIEXPORT jint JNICALL Java_com_example_dualsensebridge_AudioBridgeService_nativeWrite(JNIEnv *e,jobject o,jshortArray pcm,jint frames) {
    (void)o; if(!dev||!running) return last_error?last_error:LIBUSB_ERROR_NO_DEVICE;
    if(frames<1) return 0;
    jsize len=(*e)->GetArrayLength(e,pcm); if(len<frames*2) return LIBUSB_ERROR_INVALID_PARAM;
    jshort *p=(*e)->GetShortArrayElements(e,pcm,NULL); if(!p) return LIBUSB_ERROR_NO_MEM;
    int pos=0;
    while(pos<frames) {
        unsigned char b[PACKET_BYTES]={0}; int n=frames-pos; if(n>FRAMES)n=FRAMES;
        for(int i=0;i<n;i++) {
            int k=i*8; uint16_t l=(uint16_t)p[(pos+i)*2],r=(uint16_t)p[(pos+i)*2+1];
            b[k]=l&255;b[k+1]=l>>8;b[k+2]=r&255;b[k+3]=r>>8;
        }
        pthread_mutex_lock(&lock);
        while(count==QUEUE_CAP && running) pthread_cond_wait(&cond,&lock);
        if(!running) {int er=last_error?last_error:LIBUSB_ERROR_NO_DEVICE;pthread_mutex_unlock(&lock);(*e)->ReleaseShortArrayElements(e,pcm,p,JNI_ABORT);return er;}
        memcpy(queue[wr],b,PACKET_BYTES); wr=(wr+1)%QUEUE_CAP; count++; pthread_cond_broadcast(&cond);
        pthread_mutex_unlock(&lock); pos+=n;
    }
    (*e)->ReleaseShortArrayElements(e,pcm,p,JNI_ABORT); return 0;
}
JNIEXPORT void JNICALL Java_com_example_dualsensebridge_AudioBridgeService_nativeStop(JNIEnv *e,jobject o) {
    (void)e;(void)o; if(!ctx&&!dev)return;
    pthread_mutex_lock(&lock); running=0; count=0; pthread_cond_broadcast(&cond); pthread_mutex_unlock(&lock);
    if(thread_started){pthread_join(event_thread,NULL);thread_started=0;}
    cleanup_pool();
    if(dev){libusb_set_interface_alt_setting(dev,IF_AUDIO,0);libusb_release_interface(dev,IF_HID);libusb_release_interface(dev,IF_AUDIO);libusb_close(dev);dev=NULL;}
    if(ctx){libusb_exit(ctx);ctx=NULL;}
    last_error=0;
}
