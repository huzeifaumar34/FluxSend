# FluxSend

Transferência de arquivos entre aparelhos próximos, sem internet: de Android para Android, ou de Android para Windows.

## O que faz
- Envia arquivos, pastas, fotos, vídeos, músicas e apps (inclusive os divididos em vários APKs).
- Conecta por QR, com TLS e conferência SHA-256 de cada arquivo.
- Retoma transferências interrompidas.
- Continua em segundo plano, com o progresso na notificação.
- Instala os APKs recebidos e reproduz vídeos e músicas antes do envio (toque e segure).
- Guarda um histórico.

## Baixar
Em [Releases](../../releases/latest): o `.apk` (Android 10 ou mais novo) e o `.zip` (Windows).
Use a versão mais recente em todos os aparelhos. Versões anteriores à 0.8 não são compatíveis.

## Android para Android
1. Instale nos dois celulares e ligue o Wi-Fi (Android 10 a 12: ligue também a localização no que recebe).
2. Celular A: **Receber**. Celular B: **Enviar**, escolha os itens e leia o QR.

Os arquivos chegam em `Download/FluxSend`.

## Android para Windows
1. Extraia o `.zip` e abra `FluxSend/FluxSend.exe`. Permita o acesso em redes privadas se o Windows perguntar.
2. Com o celular na mesma rede local (o PC pode estar no cabo): **Enviar**, escolha os itens e leia o QR do computador.

Os arquivos chegam em `Downloads/FluxSend`. O celular que envia não pode ser o ponto de acesso (hotspot) da rede.

## Limitações
- Pastas vazias não são recriadas.
- Um app dividido pode não funcionar num aparelho de modelo diferente.

## Compilar
O GitHub Actions compila tudo. Cada envio de código para a `main` publica em Releases a versão indicada em `app/build.gradle.kts`.

| Pasta | Conteúdo |
|---|---|
| `app/` | App Android (Kotlin, Jetpack Compose) |
| `desktop/` | Receptor Windows (Compose Desktop) |

### Assinatura fixa
Sem ela, cada build usa uma chave diferente e é preciso desinstalar antes de atualizar.

    keytool -genkeypair -keystore ~/fluxsend.jks -alias fluxsend -keyalg RSA -keysize 2048 -validity 10000
    base64 -w0 ~/fluxsend.jks > ~/fluxsend.b64

Em Settings > Secrets and variables > Actions, crie `KEYSTORE_BASE64` (conteúdo do `.b64`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` e `KEY_PASSWORD`. Guarde uma cópia do `.jks` e nunca o envie ao repositório.

## Licença
[GNU GPL v3](LICENSE). Pode usar, modificar e redistribuir; versões redistribuídas têm de continuar abertas, sob a mesma licença.
