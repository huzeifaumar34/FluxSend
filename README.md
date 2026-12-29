# FluxSend: etapa 1

Conecta dois celulares por QR e troca uma mensagem de teste.

## Enviar ao GitHub (Debian no Termux)
Crie antes um repositório vazio. Dentro da pasta FluxSend:

    apt update && apt install -y git
    git init && git add . && git commit -m "Etapa 1"
    git branch -M main
    git remote add origin https://github.com/SEU_USUARIO/FluxSend.git
    git push -u origin main

Como senha, use um token do GitHub com permissão para o repositório e para workflows.

## Baixar o APK
GitHub > Actions > execução mais recente > Artifacts > FluxSend-apk.

## Assinatura fixa (recomendado)
Sem isso, cada build usa uma chave diferente e é preciso desinstalar antes de atualizar.

    apt install -y default-jdk-headless
    keytool -genkeypair -keystore ~/fluxsend.jks -alias fluxsend -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 ~/fluxsend.jks > ~/fluxsend.b64

Em Settings > Secrets and variables > Actions, crie:
KEYSTORE_BASE64 (conteúdo do .b64), KEYSTORE_PASSWORD, KEY_ALIAS (fluxsend) e KEY_PASSWORD (igual à do keystore).
Guarde uma cópia do .jks e não o envie ao repositório.

## Teste
1. Instale nos dois celulares, com o Wi-Fi ligado (Android 10 a 12: ligue também a localização).
2. Celular A: Receber. Celular B: Enviar e escaneie o QR.
3. Os dois devem mostrar "Conectado!".
