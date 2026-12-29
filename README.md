# FluxSend

Envia arquivos, pastas, fotos, vídeos, músicas e apps entre dois celulares Android, sem internet.
Os dois aparelhos precisam da mesma versão (1.0, 0.9 e 0.8 conversam entre si).

## Enviar ao GitHub (Debian no Termux)
Crie antes um repositório vazio. Dentro da pasta FluxSend:

    apt update && apt install -y git
    git init && git add . && git commit -m "Etapa 1"
    git branch -M main
    git remote add origin https://github.com/SEU_USUARIO/FluxSend.git
    git push -u origin main

Como senha, use um token do GitHub com permissão para o repositório e para workflows.

## Baixar
Em [Releases](../../releases/latest): o `.apk` para Android e o `.zip` para Windows.
Cada envio para a `main` publica a versão indicada em `app/build.gradle.kts`.

## Assinatura fixa (recomendado)
Sem isso, cada build usa uma chave diferente e é preciso desinstalar antes de atualizar.

    apt install -y default-jdk-headless
    keytool -genkeypair -keystore ~/fluxsend.jks -alias fluxsend -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 ~/fluxsend.jks > ~/fluxsend.b64

Em Settings > Secrets and variables > Actions, crie:
KEYSTORE_BASE64 (conteúdo do .b64), KEYSTORE_PASSWORD, KEY_ALIAS (fluxsend) e KEY_PASSWORD (igual à do keystore).
Guarde uma cópia do .jks e não o envie ao repositório.

## Windows
1. Baixe o .zip do Windows em Releases, extraia e abra FluxSend/FluxSend.exe.
2. Permita o acesso em redes privadas se o Windows perguntar.
3. No celular (1.0 ou mais novo), na mesma rede: Enviar, escolha e leia o QR do computador.

Os arquivos chegam em Downloads/FluxSend do computador.

## Teste
1. Instale nos dois celulares, com o Wi-Fi ligado (Android 10 a 12: ligue também a localização).
2. Celular A: Receber. Celular B: Enviar, escolha os itens e escaneie o QR.
3. Para testar a retomada: desligue o Wi-Fi do emissor no meio de um arquivo grande, religue e toque em "Tentar de novo".

Toque e segure um vídeo ou música para reproduzir. APKs recebidos têm botão Instalar (também no Histórico).
A transferência continua em segundo plano, com o progresso na notificação.
Pastas vazias não são recriadas. Os arquivos chegam em Download/FluxSend.
