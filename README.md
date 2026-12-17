# DualSense Audio Bridge (Android / arm64-v8a)

Projeto de referência para Android 10+ que captura áudio de reprodução permitido via AudioPlaybackCapture e tenta encaminhá-lo ao endpoint isócrono OUT do DualSense USB.

## Build na nuvem

1. Abra Actions e execute Build Android APK (ou faça push em main/master).
2. Baixe o artefato DualSenseAudioBridge-debug da execução concluída.

O workflow usa JDK 17, Android SDK, NDK 27.2 e CMake 3.22.1. O CMake baixa libusb 1.0.27 pelo FetchContent.

## Instalação e uso

- Conecte o DualSense ao Galaxy S25 FE com cabo USB-C que suporte dados.
- Instale o APK de debug.
- Abra o app, autorize o dispositivo USB e conceda RECORD_AUDIO e a captura de tela/áudio.
- Comece com volume 48. Aumente com cuidado.
- Toque em Parar antes de desconectar o controle.

## Limitações

- AudioPlaybackCapture só recebe áudio de apps/streams que permitem captura. Alguns jogos, serviços protegidos e apps com política restritiva não serão capturados.
- A permissão MediaProjection é temporária e precisa ser concedida pelo usuário em cada sessão.
- O relatório HID de entrada é lido uma vez na inicialização; byte 54 é registrado para diagnóstico.
- O código usa os endpoints/interfaces informados. Firmware, descritores ou comportamento do kernel Samsung podem exigir ajustes.
- O app ainda precisa ser testado no hardware real. A compilação do APK não certifica funcionamento acústico nem compatibilidade do firmware.

## Notas técnicas

- USB: VID 054c, PID 0ce6.
- IF 1 / Alt 1 / EP 01: isócrono OUT.
- IF 3 / EP 03: HID interrupt OUT; report de 48 bytes, ID 02, flag B0.
- Áudio: PCM signed 16-bit little-endian, 48 kHz, L/R + dois canais de haptics zerados.
- Volume inicial: 48/127.

Comece com volume baixo para proteger a audição.
