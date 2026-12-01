# P30: Gemini Live no TAMA V2 Test

**Estado da fonte: implementado no Test, com prova JVM parcial. Android e provedor real `NOT_RUN`.**
A implementação não substitui os aceites de ditado, STT/TTS, custo ou áudio no aparelho. Não foi
feito build do APK, nem chamada ao Google, nem consulta à conta do proprietário.

## Uso e limites

- Entrada **Chat → + → Gemini Live**, só no app paralelo `ai.tama.assistant.tamav2test`.
  Escolha explícita de uma conta Gemini habilitada, com chave própria e endereço oficial.
  Login OAuth, relay, endpoint personalizado e contas sem chave não são usados.
- **Iniciar sessão** confirma envio de áudio ao Google e possível cobrança. O app pede permissão
  de microfone e espera `setupComplete` antes de gravar. A interface pausa a leitura em voz alta
  antes de abrir a captura. Não alterna a seleção de voz ou modelo do chat.
- PCM16 mono little endian, entrada a 16 kHz em quadros de até 20 ms, saída a 24 kHz. O áudio
  flui em ambas as direções. Uma interrupção do servidor limpa a resposta pendente. A fila
  excedida, a perda de foco ou uma falha encerram a sessão sem reenviar áudio.
- Socket dedicado para `BidiGenerateContent` na Developer API `v1beta`, modelo
  `gemini-3.1-flash-live-preview`, modalidade `AUDIO`. Chave no cabeçalho `x-goog-api-key`, não
  na URL. O cliente não usa proxy, redirect, retry ou fallback. Valida conta e chave antes
  da conexão, do envio de setup, da captura e periodicamente durante a sessão.
- **Stop**, fechar o diálogo, mudar de conversa ou sair do primeiro plano interrompe a sessão.
  O limite da abertura é de 12 segundos e o da sessão é de quatro minutos. Não há sessão em fundo,
  retomada automática, ferramenta, câmera, anexos ou gravação local de áudio. Política de dados
  e preço do provedor não foram verificados nessa conta.

## Provas executadas

| Recorte | Resultado e limite |
| --- | --- |
| `GeminiLiveSessionTest` | 14 casos de sessão e protocolo: formato de áudio, setup, captura só após aceite, veto de primeiro plano, revogação, Stop, áudio simultâneo, limpeza na interrupção, timeout, fila limitada e falhas sem retry. `LiveAudio` e socket substituídos por fixtures. |
| `GeminiLiveSocketTest` | 3 casos com APIs reais de OkHttp 4.12.0 e Okio 3.6.0, `WebSocket.Factory` falso: endereço/header sem chave na URL, recusa de chave malformada, limite de envio/recepção, códigos de falha sanitizados. Sem conexão de rede. |
| `AndroidLiveAudio` | Compilado junto com o núcleo no Kotlin/JVM 2.1.0 contra assinaturas públicas Android API 26 de um arquivo de referência. Não executou `AudioRecord`, `AudioTrack` ou foco em Android. |
| UI e recursos | Sintaxe Kotlin/PSI em oito fontes, incluindo `ChatScreen` e o diálogo; oito chaves `nm_live_*` nos 17 arquivos `nm_strings.xml`. Sem typecheck Compose, compilação de recursos ou revisão visual. |

**17/17 JUnit no host**, com JDK 21, Kotlin 2.1.0, coroutines JVM 1.6.4 do compilador e
JSON-java 20231013. O Android usa coroutines 1.9.0. Essa execução não substitui Gradle, Compose,
manifesto, permissões, áudio, lifecycle ou reprodução física. As fontes dos testes estão em
`android/src/android/app/src/test/java/ai/tama/voice/`. Não foram adicionadas dependências ao APK.

## Próxima validação, sem POCO

1. Em executor Android autorizado, monte e execute no mesmo checkout preparado para a
   [QA local](TAMA_V2_HANDOFF_ANDROID_QA.md). Inclua `:app:testTamaTestUnitTest --tests 'ai.tama.voice.*'`
   numa montagem sem upload, e registre lint, exit e a fonte real. Não use o workflow que publica APK.
2. Em guest descartável com rede bloqueada, verificar o menu apenas no Test, o aviso antes de
   qualquer tentativa de captura, a recusa de permissão, o bloqueio ao trocar de chat e o Stop
   durante conexão. Provar liberação de áudio e que ditado/Read Aloud ainda funcionam separadamente.
   Não usar uma conta real nem abrir egress no guest para fazer passar um teste de interface.
3. Sessão Google, áudio fim a fim e voz no dispositivo são aceites separados, só após autorização
   de custo/conta e cumprimento do [portão pré-aparelho](TAMA_V2_MATRIZ_ANDROID_QA.md#portao-pre-aparelho).
   O modelo ser anunciado no catálogo não garante que a conta pode usá-lo.

## Diagnóstico anterior (não descreve a fonte atual)

`LIVE_NOT_IMPLEMENTED_IN_TAMA_V2`, inspeção estática da árvore Test em `f09e8816bc59d093ec2dff00ac95e7042354f20b`. Nenhum ID Live selecionado em uma sessão Live; não há rota automática, override por conversa ou fallback **Live** a corrigir nesse código. Este resultado não é um teste de disponibilidade da API ou da conta do proprietário.

| Superfície inspecionada | Evidência e limite |
| --- | --- |
| Catálogo incorporado `android/src/android/app/src/main/assets/models-dev-api.json` | Tem entradas `gemini-3.1-flash-live-preview` e `gemini-3.5-live-translate-preview` na entrada Google; `google/gemini-3.8-live`, `google/gemini-3.8-live-extended-thinking` e `google/gemini-3.5-transcribe-live` em Vercel. Metadados de catálogo não instanciam protocolo Live. |
| `com/openminis/app/provider/gemini/GeminiProvider.kt:56,124–173,229–238` | Modelo do provider de chat, notadamente `gemini25Flash` no construtor; HTTP `streamGenerateContent?alt=sse`, `functionCall` no fluxo de chat. Não é `BidiGenerateContent`. `ai/tama/pricing/DocumentedChatDispatch.kt` e `ProviderEndpoints.kt:35,56` usam os caminhos HTTP do Test, não handshake de sessão Live. |
| `com/openminis/app/provider/voice/VoiceProviderFactory.kt:97–106`, `VoiceProviderVendors.kt:452–498` | `GeminiVoiceProvider` usa HTTP `generateContent` com modalidade AUDIO para sintetizar texto, decodifica PCM da resposta. TTS não é mic/voz Live em mão dupla. |
| `android/src/android/app/src/main/AndroidManifest.xml:10`, `ui/chat/voice/InlineVoiceInputPanel.kt:324–353`, `data/repository/ProviderRepository.kt:2112–2171,2255–2332` | Há permissão de microfone, reconhecimento/transcrição e seleção persistida para entrada e saída de voz. Não há slot Gemini Live. A busca por `newWebSocket` no app encontrou Hub, DashScope e o TTS de Xunfei (`VoiceProviderVendors.kt:346–373`), não a API Live do Gemini. Busca aditiva por `BidiGenerateContent`, `realtimeInput` e `LiveServerMessage` não encontrou implementação Android. |
| `android/src/android/app/build.gradle.kts:246–251` | Comentário sobre JPEG para modelo em tempo real e dependências CameraX; não há binding `androidx.camera` nas fontes Kotlin/Java do app que conecte câmera à API Live. Não confundir comentário ou dependência com sessão ativa. |
| `ChatViewModel.kt:5345–5464`, `GeminiProvider.kt:229–238,265–283` | Seleção e fallback de chat, chunks de tools e cancelamento do HTTP. Esse grafo não abre a sessão Gemini Live. Não há caminho Live para áudio/microfone, aceite→execução→retorno de ferramenta, interrupção, Stop ou reconexão. A existência desses mecanismos fora de Live não é evidência do protocolo. |

**Níveis de comprovação:** código: inspeção concluída; JVM e guest Android: nenhuma execução Live (não há rota, provas de chat não se aplicam); API autorizada: não consultada; aparelho físico: não testado. ID efetivo e reserva Live: não aplicáveis. Não substituir seleção manual ou adicionar retry de 2.5 por conta própria.

Na inspeção anterior, o `ESTADO-ATUAL.md` não foi localizado. Não se importou código ou configuração do GabiTama. Latências e ferramentas reportadas pelo proprietário continuam evidência do ambiente dele, não do APK Test. Naquela fonte, provas de voz Live ainda não se aplicavam.
