# FluxSend

App de transferência de arquivos entre aparelhos próximos, sem internet, com foco em velocidade e numa interface marcante.

## 1. Escopo

| Item | Definição |
|---|---|
| Fase 1 | Android → Android |
| Fase 2 | Windows (envio do Android para o PC) |
| Android mínimo | 10 (API 29) |
| Distribuição | APK direto, sem Play Store por enquanto |
| Linguagem | Kotlin (C++ só se os testes mostrarem gargalo) |
| Interface | Jetpack Compose |
| Desenvolvimento | Debian no Termux |
| Build | GitHub Actions |

**Conteúdo suportado:** arquivos, pastas (mantendo a estrutura), fotos, músicas, vídeos e apps.

## 2. Fluxo de uso

1. Quem vai receber toca em **Receber**. O app cria o grupo Wi-Fi Direct e mostra o QR.
2. Quem vai enviar toca em **Enviar**, escolhe os itens e escaneia o QR.
3. O Android pede a confirmação da conexão.
4. A transferência começa, com progresso e velocidade em tempo real.
5. Ao terminar, os dois lados veem o resumo.

## 3. Conexão

- Receptor: `WifiP2pManager.createGroup`, pedindo a banda de 5 GHz. Se falhar, usa 2,4 GHz e avisa o usuário.
- Emissor: conecta com `WifiNetworkSpecifier` e vincula o socket a essa rede.
- **Windows:** o PC e o celular usam a rede local existente; o QR não leva SSID nem senha.
- **Conteúdo do QR:** versão do protocolo, SSID, senha, IP, porta, token da sessão e impressão digital do certificado.

## 4. Protocolo de transferência

Independente do tipo de conexão, para ser reaproveitado no Windows.

- TCP com TLS. O emissor só aceita o certificado cuja impressão digital veio no QR.
- O receptor só aceita quem apresentar o token da sessão.
- Sequência: `HELLO` → `MANIFEST` (nomes, caminhos, tamanhos) → `ACCEPT` (o que já existe) → `DATA` → `DONE`.
- Arquivos enviados em fluxo contínuo na mesma conexão, em blocos grandes (tamanho ajustado nos testes).
- Sem compressão.
- Retomada a partir do último byte gravado.
- Verificação SHA-256 por arquivo.
- O receptor rejeita caminhos que saiam da pasta de destino (ex.: `../`).

**Destino:** `Download/FluxSend/`

## 5. Telas

1. Início (Enviar / Receber)
2. Seleção (abas: Arquivos, Vídeos, Apps, Fotos, Músicas), com reprodutor no toque longo
3. QR (mostrar ou escanear)
4. Transferência
5. Resumo
6. Histórico

## 6. Visual: "portal de energia"

Tema escuro com cores neon.

| Momento | Animação |
|---|---|
| Início | Dois orbes que "respiram" e se expandem na próxima tela |
| Seleção | Miniatura voa até uma cápsula que vai enchendo |
| QR | Montagem com partículas e anel pulsante; o código fica parado na leitura |
| Conexão | Feixe de luz ligando os aparelhos |
| Transferência | Partículas no ritmo dos MB/s reais, com velocímetro |
| Conclusão | Explosão de brilho e vibração curta |

A transferência roda separada da interface. As animações são reduzidas em aparelhos fracos e pausadas com a tela apagada.

## 7. Permissões

- Câmera (ler o QR)
- Dispositivos Wi-Fi próximos (Android 13+) ou localização (Android 10 a 12)
- Acesso a arquivos (todos os arquivos no Android 11+)
- Rede e Wi-Fi
- Serviço em primeiro plano e notificações

## 8. Build e assinatura

- O GitHub Actions compila o APK e o programa do Windows; a `main` publica em Releases.
- A chave de assinatura fica nos Secrets do GitHub (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
- A chave **nunca** vai para o repositório. Guarde uma cópia de segurança dela.

## 9. Etapas

- [x] **1. Conexão:** projeto base, build no Actions e conexão por QR entre dois celulares.
  - Pronto quando: os dois trocam uma mensagem de teste.
- [x] **2. Um arquivo:** envio e medição de velocidade.
  - Pronto quando: o arquivo chega idêntico (SHA-256).
- [x] **3. Vários e pastas:** manifesto, estrutura de pastas e retomada.
  - Pronto quando: uma transferência interrompida continua de onde parou.
- [x] **4. Interface:** tema, animações e histórico.
- [x] **5. Windows:** app em Compose Desktop, na mesma rede local.

Ainda por fazer do visual: a expansão dos orbes para a próxima tela e a montagem do QR com partículas.
As etapas estão implementadas; faltam os testes em aparelhos reais.

## 10. Meta de velocidade

De 30 a 80 MB/s em 5 GHz, em boas condições. É uma meta a medir, não uma garantia: depende do hardware, da interferência e do armazenamento.
