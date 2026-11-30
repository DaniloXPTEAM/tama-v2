# TAMA V2 Test: chamadas de ferramenta, referências e custo

Para o relato do POCO de 25/11/2026, ver [a incidência da edição com foto e do erro textual](TAMA_V2_POCO_INCIDENCIA_2026_11_25.md). Os casos abaixo são históricos e não determinam a causa do erro textual novo.

## Identidade e escopo

`INSTALLED_BUILD=UNKNOWN`. Base da investigação: `701397c74e287c5a4bf71e27ab057de01c3a2651`, na branch `arena/a4704b56-tama-v2`, [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7). Sem ADB disponível, dispositivo conectado ou outra leitura autorizada do pacote instalado. A [entrega privada registrada](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45016375612) foi de `e15feb1e8246bfeb2bb202db78eda46013833b3a`, `ai.tama.assistant.tamav2test`, `1.0.9-tama.1-teste.3` (530), SHA-256 do APK `43ef5f3db4bff5752831eefc360d15d01aa11a9a2dbc3023506dedf29d62f845`, certificado `e59cba96efa4eb219ed5a1903fd68f87aabb6cd27507cd6f88d104e25e0f934f`. A diferença líquida dessa fonte para `701397c` é a retirada de um workflow temporário. Mesmo pacote, versão e certificado não distinguem compilados diferentes. Falta medir o hash do APK instalado e compará-lo ao recibo.

Nas capturas disponíveis, `image-2` mostra Agnes como **chat**, pedidos isolados de desenho e um erro genérico, sem evidência de reenvio automático; `image-3` mostra **Laguna XS 2.1 no chat** e **Agnes 2.1 Flash no slot**. `image-4` mostra chat textual e um cartão “Criar imagens” em falha após uma pergunta de capacidade, sem prova de que houve POST; `image-5` mostra uma captura anexada para **leitura**, não uma edição; `image-6/7` mostram o cartão Shell e o gato visível. `image-8` é um diálogo de autorização pendente; `image-9` mostra uma execução Shell separada, não o recibo daquele gato. `image-10/11/13/14/15` mostram tags ou resultados simulados no balão; `image-12` mostra outro retorno em texto. Os horários visíveis e os nomes de arquivos formados pelo relógio do app não são datas de captura certificadas. Nenhuma dessas imagens mostra origem, SHA, assinatura, código da versão, configuração de custo simultânea ou resposta de rede da tentativa atual. A captura do Studio fora do Android e a de CI histórico não são evidência do pacote do Poco. Não houve tentativa real, instalação, publicação ou alteração de preferências nesta rodada.

## Registro por caso

As colunas abaixo separam observação histórica de explicação rastreada no código. `UNKNOWN` não é negação, nem zero envios. `A1` é apenas o rótulo local da conta de imagem exibida, `C1` da conta de chat exibida; não é prova de que as contas permaneceram iguais entre tentativas. Fixtures usam dados e contas sintéticos independentes.

| Campo | Geração simples (gato) | Anexo / referência | Tool call como texto | Custo |
|---|---|---|---|---|
| `INTENT` | Criar imagem nova. | Relato de usar referência; a captura disponível comprova a solicitação de leitura de uma tela. | Executar ação pedida, não mostrar marcação. | Requisição que o app informou ter bloqueado; etapa exata `UNKNOWN`. |
| `REQUIRED_CAPABILITY` | Geração por prompt, separada de chat/funções. | Leitura de pixels para explicar; edição/condicionamento que receba o arquivo para criar a partir da imagem. | Função estruturada no protocolo e ferramenta oferecida. | Evidência que cubra **a requisição**, ou autorização aplicável de custo não comprovado sem filtro que a proíba. |
| `SELECTED_ROUTE` | Cartão `shell_execute` em Agente, Agnes `agnes-image-2.1-flash` no slot (`A1`); atalho nativo no código para pedido isolado, não provado nesta captura. | Cabeçalho NVIDIA (`C1`); Grupo/gerador de edição em uso `UNKNOWN`. | Laguna XS 2.1 mostrado em configuração NVIDIA (`C1`); balões em Agente completo; entrada exata no request físico não observada. | Modelo, conta, modo de seleção e filtro na tentativa `UNKNOWN`. Não imputar o bloqueio ao modelo de imagem ou ao chat a partir de outro horário. |
| `MODEL_CAPABILITIES` | Slot Agnes: imagem; Laguna é o chat, não o gerador. | Laguna: texto/Tools anunciados, sem entrada nativa de imagem. Agnes selecionada pode receber referências no caminho **Manual** existente, sob condições abaixo. | `poolside/laguna-xs-2.1`: NVIDIA anuncia Function Calling, texto→texto; não confundir com Structured Output genérico. | Por modelo, modalidade, protocolo e rota exatos; preço de chat não é permissão para visão auxiliar nem mídia. |
| `TOOL_SCHEMA_OFFERED` | Registro físico `UNKNOWN`. Atalho: não envia schema ao chat. Shell real é uma função do chat, não uma tag. | `read_image` só quando elegível; `generate_image` tem `prompt` e `size`, não referencia; caminho Manual existente usa `shell_execute`. O schema físico é `UNKNOWN`. | `UNKNOWN` físico. Na fixture OpenAI/NVIDIA, JSON `tools[].function` com `generate_image` e `tool_choice=auto`; em LEAN, sem schema. | Sem novo schema transmitido no bloqueio local da fixture; o schema do aparelho é `UNKNOWN`. |
| `AUTHORIZATION_STATE` | Há diálogo separado com o modelo exato em outra captura. Grant, duração e estado Auto do gato `UNKNOWN`. | Visão auxiliar só Manual com membro/chave/destino/custo elegíveis; edição Manual exige consentimento fresco. Estado físico `UNKNOWN`. | XML não dá consentimento nem é tool use. A chamada estruturada continua sujeita à precondição de intenção e aos guardas do executor. | `UNKNOWN` físico. Autorização de conta/modelo em Auto, permissão de custo do processo e autorização de custo automático são independentes. |
| `COST_DECISION` | Tarifa real `UNKNOWN`; declarações do cadastro não provam a tarifa da conta. | Prova do chat não cobre auxiliares, nem reaproveita grant de imagem. | O texto não provoca envio à ferramenta; tarifa do chat que respondeu `UNKNOWN`. | Guardas demonstrados em fixtures: ticket de chat compatível permite; sem ticket/consentimento ou com payload não coberto recusa antes do POST correspondente. |
| `TOOL_CALL_TYPE` | Cartão Shell na tentativa observada; não comprova `generate_image` nativo. | Nenhum evento estruturado observado na leitura da captura. | `content` textual nas capturas; não há prova de evento de função paralelo. | `NONE` nos bloqueios locais de teste; `UNKNOWN` no Poco. |
| `DISPATCH_RESULT` | Há evidência de execução Shell e imagem renderizada; contagem/rede `UNKNOWN`. A fixture do pedido isolado usa uma chamada de mídia e zero de chat. | Sem despacho de edição confirmado. | Nada pôde ser executado **daquele texto**. O wire controlado distingue `delta.content` de `delta.tool_calls`; só este último transforma em eventos nativos. | Fixtures com contagem explícita; sem acesso para contar a rede do aparelho. |
| `TOOL_RESULT` | Gato exibido. | Miniatura do usuário comprova anexo na UI, não que pixels chegaram ao cliente, nem houve edição. | `ok:true` e caminhos no balão não são recibos. | Nenhum resultado de ferramenta no bloqueio pré-POST da fixture; `UNKNOWN` físico. |
| `FINAL_RESPONSE` | Imagem visível, diferente do balão com link fictício. | Resposta pediu o nome do provedor; não prova que interpretou pixels. | Antes: texto, JSON ou caminho aparente. No código auditado, o filtro ocultava o sufixo mas ainda podia exibir uma alegação anterior e sugerir `/imagem`. | Motivo e ação dependem da etapa; o balão, sozinho, não informa HTTP, o modelo bloqueado ou chamadas anteriores. |

## Causas, correção limitada e riscos

- **A: intenção e protocolo.** A [ficha pública do modelo](https://build.nvidia.com/poolside/laguna-xs-2.1) anuncia Function Calling e só texto. A [referência NIM](https://docs.api.nvidia.com/nim/reference/poolside-laguna-xs-2-1) descreve Chat Completions e depende do servidor para produzir a forma estruturada. O catálogo empacotado traz `tool_call=true` para o mesmo ID; `ProviderRepository.tamaModelMetadata` pode alimentar `Need.TOOLS` em uma conta elegível. Não observamos a resposta bruta ou o schema daquela requisição no Poco. `AgentTools` → `TurnRequestPlanner` → `OpenAIProvider` constrói os schemas; `delta.tool_calls` com nome/ID completos → `ToolCallComplete` → `nmDispatchToolCalls` valida oferta, argumentos e término e devolve o resultado pelo ID. `delta.content` não percorre esse caminho. `nanomuse-media.image` escrito em XML não é o nome de uma função oferecida.
- **Reprodução anterior ao patch:** “Crie uma iamgem de um gato, e diga o que fez.” não cabe no atalho simples; `ImageRequestIntent` reconhecia o imperativo, mas `TurnRouter` o levava a LEAN sem schema. O Test agora usa a mesma evidência de intenção para planejar o schema. O pedido **isolado** da captura 2, com “iamgem”, já era elegível ao atalho no código de base quando satisfeitas as precondições; a reprodução do composto não explica por si o erro daquela captura. Perfil Leve **explícito**, orçamento, lista enviada e permissão continuam valendo. Havia dois autores da sugestão `/imagem`: o texto local `nm_image_raw_tool_text` e `MediaPrompt`. O teste de uma transcrição com prefixo falso mostrou o prefixo sobreviver e contar como conclusão para a regra de confirmação de fallback. No patch, o filtro sinaliza a imitação e a VM retira só o texto dessa resposta, sem apagar recibos/chamadas estruturadas. Em XML sem chamada real, a resposta é aviso local, não conclusão do modelo, nem gatilho para reenvio. O recuo é limitado ao trecho da resposta atual e cancela o texto agendado na UI. Um fallback autorizado por erro real reposiciona esse trecho após o cartão local, sem reaproveitar chamadas incompletas. Em Retomar, o lembrete interno não substitui o pedido original. Uma transcrição já detectada que feche o fluxo sem evento terminal não vira um erro de conexão criado pelo app. Erros reais e chamadas nativas incompletas continuam sujeitos às regras anteriores. O contabilizador ainda pode registrar tokens de um chat enviado. O comando continua disponível se a pessoa o pedir expressamente.
- **Rota alternativa.** Auto só entre entradas salvas que passem capacidade, credencial/destino, revisão, autorização exata, filtro de gratuidade, custo, saúde e orçamento. Fallback Manual usa o grupo já configurado, consentimento do membro, regra própria de custo automático e verificações na troca e no envio; não é seleção global. Nenhuma alternativa elegível foi demonstrada nas configurações do Poco. As regras de troca motivadas por um erro de protocolo comprovado permanecem. A imitação textual não prova que o catálogo está errado, não ratifica um candidato provisório e não seleciona outro modelo/conta.
- **B: referência.** `prepareUserAttachments` salva o `mediaRef`, copia o original para a sessão e pode redimensionar a cópia enviada ao chat nativo. Anexo ilegível ou cópia de sessão ausente precisa ser verificado no aparelho; falha de leitura/persistência anterior à criação do `mediaRef` ainda pode deixar o anexo fora de um envio. `AttachmentVision` projeta o histórico textual sem pixels, mantendo caminhos e IDs; `VisionGroupResolver` pode ler no Manual se permitido. Só a descrição segue ao chat textual. `ImageGenerationTool` é prompt-only. Reproduzimos que, sem novo anexo, “Crie uma imagem usando a foto anterior como referência.” passava pelo atalho prompt-only. O Test agora exclui essas referências explícitas, incluindo “a partir dessa foto”, do atalho e não oferece a ferramenta prompt-only no turno com referência ou imagem anexada, nem em FULL. Não muda a rota nativa de leitura, não ignora a checagem de arquivo/Grupo e não inventa uma referência.
- **Limite concreto da Agnes.** O código tem operação Manual existente `nanomuse-media image --from …` para o arquivo alcançável e para os modelos Agnes 2.1/2.0 aceitos, com consentimento fresco. `AgnesImageApi` aceita PNG/JPEG/WebP até 10.000.000 bytes por referência e usa array de dados da imagem; o contrato alternativo só é usado após rejeição de schema inequívoca. Isso é capacidade do caminho Manual implementado, não validação do serviço ou da conta. No Auto o executor recusa `--from` com `automatic_image_edit_unavailable`. Uma leitura sem visão/Grupo apto ainda pode ser recusada antes de o chat oferecer Shell. Ligar uma operação nativa garantida ao arquivo e à autorização de edição, ou permitir edição Auto, exigiria alteração no contrato do executor de mídia protegido. Não feito. A orientação agora exige a referência real no caminho Manual, em vez de tratar `--from` como opcional ou substituir por descrição. Não garantimos que texto livre de um modelo persuadido a chamar Shell escolha a operação certa.
- **C: custo mantido.** `ModelCostGuard.Blocked` inclui falta de permissão temporária e a recusa de um ticket cujo corpo/destino/modelo não é coberto. `FreeModelList.Blocked` é outra regra: filtro ativo, evidência inválida ou pagamento recusado. `VisionGroupResolver.Access.COST_BLOCKED` é um terceiro ponto local (auxiliar). Em `nmAutoSelect` pode nem haver candidato; isso não é um POST recusado remotamente. O catálogo contém zero de tokens para o ID Laguna; a ficha anuncia um endpoint gratuito e a referência NIM distingue os termos de teste. Isso não confirma a tarifa da conta. A implementação só aceita a evidência de NVIDIA para o `poolside/laguna-xs-2.1` no endpoint/protocolo exato, revisão vigente, conta atual e corpo **textual** compatível com `DocumentedOpenAIChatBody`. As funções locais são permitidas no corpo; um `image_url` não. Uma chave aceita num GET de catálogo não aprova uso. Não comprovamos autorização mal aplicada no Poco e **não alteramos a política**.
- **Ação em caso de bloqueio.** Conferir separadamente perfil **Modo: Automático**, **Seleção automática de modelos**, conta/modelo selecionados e filtro de gratuitos na tentativa. Se só gratuitos estiver ativo, manter a restrição e escolher uma rota existente comprovada para a operação; um chat grátis não cobre visão/edição. Quem aceita risco de cobrança pode usar os controles explícitos já existentes para a rota e a operação em questão; não desligar filtros, liberar custos globais, trocar conta ou reenviar como solução automática. O aviso sobre possível cobrança se refere a pedidos **já enviados**, não comprova cobrança nem autoriza repetição.
- **D: observabilidade real.** `/diagnostico` exato e Sobre abrem um relatório **local**, com cópia manual. Antes, o parser rejeitava o sufixo oficial `-teste.3`. O patch reconhece apenas o padrão numérico e acrescenta valores fixos ao campo `last_error_kind`: `TOOL_CALL_AS_TEXT`, `MODEL_COST_UNVERIFIED`, `FREE_CHAT_NOT_ALLOWED`, `VISION_COST_UNVERIFIED`, `VISION_UNAVAILABLE`. Não são códigos HTTP. O relatório não contém commit, hash, certificado, modelo/conta, corpos, chaves, endpoints ou logs; o estado de último erro pode ser anterior. O LLM não tem acesso a esse diálogo nem vira leitor de configurações privadas. `nanomuse-media status` é uma consulta existente sob a política do Shell; texto que imita esse comando não o executa. Arena pode consultar fonte, testes e checks; não consultou log privado do aparelho.

São caminhos independentes: classificação/schema e término em A; operação/bytes e elegibilidade de visão em B; autorização/custo em C. D melhora a atribuição, mas não prova a causa física. Não houve alteração de Pip/Habitat, navegação, dados/Room, credenciais, provedores, transporte, execução Shell, `nanomuse-media`, desenho simples, permissões, preços, voz, vídeo ou assinatura. O filtro do Test pode suprimir também um trecho explicativo que contenha um dos marcadores reconhecidos; não verifica todo texto livre. Não detectamos todos os modos de pedir referência nem atestamos que uma referência histórica existe.

## Matriz controlada (sem provedor real)

`PASS` aqui é o nível indicado, não homologação física. Todos os casos no aparelho: `NOT_RUN`. O [CI da PR](https://github.com/DaniloXPTEAM/tama-v2/pull/7/checks) associa cada resultado ao SHA testado, distinto do executável entregue. Onde apenas o nome de uma fixture é citado, a linha descreve a cobertura pretendida; o estado do job daquele SHA é a referência de execução.

| ID | Evidência pertinente |
|---|---|
| R01 | `PASS` host: saudação LEAN sem schema e texto intacto. `FreeChatCompletionsWireTest` confirmou ida e volta textual em loopback, sem trocar a rota. |
| R02 | `PASS` host na classificação da geração simples. `MediaOffloadImageTest` confirmou um envio sintético e o caminho do resultado; `ImageShortcutRunnerTest` é a checagem do atalho no Gradle. |
| R03 | `PASS` host: marcação em texto não cria eventos nativos e não apaga a chamada estruturada no caso misto. Loopback com schema de Laguna verificou `delta.content`; trecho do dispatcher com executor simulado teve zero despachos para o texto. |
| R04 | `PASS` host: schema do pedido composto (falhava na base), com LEAN explícito intacto. Loopback recebeu `ToolCallComplete`; trecho do dispatcher com executor simulado aceitou exatamente uma chamada oferecida e pedida. |
| R05 | `PASS` loopback: continuação com `role=tool` e mesmo ID no corpo de Chat Completions. `AgentToolContinuationWireTest` e `StreamReceiptHostTest` verificaram parsers/serializadores de Chat, Responses, Anthropic e Gemini. Recibos e executor eram sintéticos. |
| R06 | `PASS` host: referência atual/anterior não vira prompt-only. No handler Manual simulado, sem aprovação ou sem arquivo houve 0 envios; revogar e reativar o custo antes do envio também manteve 0. Com aprovação fresca e arquivo válido, ocorreu uma edição simulada com bytes originais e saída separada. `AgnesImageApiTest` confirmou em loopback os formatos aceitos, recusa de formato/tamanho não suportado sem envio e sem replay incerto. Edição física de ponta a ponta: `NOT_RUN`. |
| R07 | `PASS` loopback: na reprodução histórica, o chat visual recebeu os bytes da referência anterior e o textual, só texto com caminho. A [correção de continuidade](TAMA_V2_AGNES_INCIDENCIA_2026_11_23.md#continuidade-da-última-imagem-e-as-perguntas-da-captura-28) retira os pixels anteriores das novas chamadas de chat no Test, sem alterar o histórico salvo. Aceite de anexo/visão físicos: `NOT_RUN`. |
| R08 | `PASS` host no schema com Grupo disponível, com modo Leve preservado. No Gradle, `VisionGroupDispatchWireTest` cobre Manual válido (1 POST), credencial/rota ausente, Auto, gratuidade e revogação (0 POSTs). |
| R09 | `PASS` host: schema prompt-only excluído inclusive em FULL com referência; trecho do dispatcher não executou chamada não ofertada ou sem intenção explícita. Handler simulado recusou `--from` em Auto. Não atesta todo gerador personalizado. |
| R10 | `PASS` loopback: validador aceita função local, e o ticket NVIDIA recusa corpo com `image_url` com zero POSTs. A recusa da visão auxiliar por custo é um caso distinto de Gradle, em `VisionGroupDispatchWireTest`. |
| R11 | `PASS` host: ticket textual compatível funcionou mantendo as duas licenças de custo desligadas; a mídia simulada respeitou a permissão individual. Autorização real: `NOT_RUN`. |
| R12 | `PASS` host nas recusas e alternativas aprovadas da política, e nos guardas do ticket em loopback. A imitação não chama o fallback. A verificação `AutoFailureSimulationTest` roda no Gradle; não reproduz a configuração física. |
| R13 | `PASS` host: texto que imita a chamada não serviu de prova de saúde ou binding. O trecho extraído retirou o prefixo falso e não produziu recibo a partir de uma abertura sem chamada completa. Exceção injetada e cancelamento da coleta simulado não viraram conclusão. |
| R14 | `PASS` host: gravação e releitura com repositório simulado e o decodificador de linhas da VM. O ID, resultado e caminho da imagem anterior sobreviveram ao fallback e à releitura junto com o aviso local; nenhuma tag falsa foi gravada como recibo. Room/exibição física: `NOT_RUN`. |
| R15 | `PASS` inspeção: sem chamadas novas de escrita de configurações nem mudança de seletores/políticas de custo. Teste físico de preservação: `NOT_RUN`. |
| R16 | `PASS` host nas comparações Test/normal. Os dois `assemble` e as identidades separadas foram verificados no CI de `afb5a44`, que tem o mesmo código Android de produção. JUnit e Compose do SHA mais novo são verificações separadas; smoke físico: `NOT_RUN`. |

Reprodução local isolada: `bash tests/host_android/tool_continuation/run.sh` (usa `TAMA_JARS_DIR` para JUnit/Hamcrest/JSON e `COROUTINES_JAR` se não estiver junto do compilador), `bash tests/host_android/chat_setup/run.sh` (repositório simulado), `bash tests/host_android/media_handlers/run.sh` (serviço de mídia falso) e `bash tests/host_android/model_use_direct/run.sh` (OkHttp/Okio/MockWebServer, apenas loopback). O workflow de verificação compila Test e normal, não instala nem retém APK de push.


**Evidência executada no JVM:** 47 verificações estáticas; 48 JUnit de continuação e intenção mais 4 DOM; 123 JUnit com trechos de preparação/gravação e repositório simulado; mídia em duas identidades simuladas, 65 casos Test e 26 normal sem falhas (1 e 40 `Assume`, respectivamente, não contados como passes). Em `model_use_direct`, 115 casos Test e 81 normal passaram (1 e 12 `Assume`); parsers e clientes reais falaram apenas com servidor de teste local. A reabertura reconstruiu modelos de mensagem dos JSONs, não uma tela Android. Os testes incluíram erros/cancelamento injetados e extração de trechos da VM, não a execução integral de Stop, Retomar, Room ou Compose. JARs locais de Okio/OkHttp/MockWebServer compilados de tags com adaptações de JVM; não substituem dependências oficiais nem a verificação Android.

**CI por revisão:** [77a53f3](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45030197403) montou os dois pacotes e verificou identidades; o teste de custo falhou porque a fixture não colocava a imagem no corpo. Corrigido em `afb5a44`: o teste primeiro verifica que há `image_url`. [afb5a44](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45031416376) repetiu montagem e identidades, mas o teste de edição esbarrou no contexto simulado incompleto. A revisão de testes seguinte prepara também o contexto de aplicação e roda a resolução de arquivos de sessão na fixture host. Consulte [os checks da PR](https://github.com/DaniloXPTEAM/tama-v2/pull/7/checks) para a conclusão do último SHA; não confundir com APK entregue.

**Próximo no Poco:** primeiro registrar identidade do pacote instalado por leitura aprovada (pacote/versão/código, digest do APK e certificado, comparar com o recibo), vincular cada captura à tentativa e anotar os 11 campos com o diagnóstico local e sem logs brutos. Reproduzir com desenho e referência sintéticos, mantendo as configurações e sem autorizar despesa de teste não combinada. Não alegar inspeção se o relatório ou dispositivo não estiver acessível. Para reversão, reverter apenas os commits desta auditoria na mesma branch, em ordem inversa, sem reinstalar, limpar dados, reativar workflow de entrega nem mudar as escolhas do dono.

## Edição com referência no modo Automático (captura #22)

O Perfil da conversa e a Seleção automática de modelos são controles distintos.
Na captura #22, a legenda “enviando de novo a imagens e referência. mantenha a
mesma modelo só mude a roupa dela” e o anexo chegaram à recusa de visão de chat.
O dono confirmou o seletor global ativo. A captura não identifica a versão
instalada, a guarda interna, se houve POST, o estado de custos ou a elegibilidade
de outros modelos da conta. Não é o arquivo original utilizado num teste.

- **Editar:** no Test, um pedido direto de edição com uma foto anexada à
  própria mensagem usa os bytes do anexo original, mantido na conversa. Não
  prepara uma cópia para inferência, não usa chat auxiliar ou Shell e não
  troca por geração sem referência. PNG, JPEG ou WebP legível, até 10.000.000
  bytes. Não procura outra foto na conversa quando falta a referência exata.
- **Selecionar e autorizar:** com o seletor global ativo, a rota exige um
  modelo Agnes cadastrado com suporte de referência na rota conhecida,
  credencial válida localmente e autorização de **imagem automática** para a
  identidade exata. Uma escolha de imagem já fixada não é substituída. A
  autorização automática não permite enviar a foto sozinha: o diálogo mostra
  modelo/conta e pede uma decisão para aquela edição. A rota, autorização,
  conta, sessão, arquivo e proteções de custo são verificadas antes do envio.
  A política existente trata os modelos Agnes da lista como *declarados*
  gratuitos, não como preço comprovado ou garantia de saldo. Não houve
  mudança no cadastro, na política de custo ou no transporte da Agnes. Uma
  recusa ou uma resposta incerta da edição não dispara outro modelo.
- **Ler:** uma pergunta de descrição ou transcrição pode usar a visão nativa
  de um modelo cadastrado, com capacidade confirmada e aprovação para chat
  automático, sem Grupo de visão. O seletor também verifica credencial,
  perfil e orçamento. Uma autorização de chat gratuito de texto não libera
  envio de pixels. Sem rota apta dentro das proteções de custo, o Test informa
  o motivo da recusa. O Grupo de visão Manual continua separado.
- **Voltar ao chat:** a referência local continua no balão e não volta como
  pixels no histórico do modelo. Para refazer, faça um novo pedido com o
  original anexado; as ações de editar e repetir do balão não convertem o
  pedido anterior em chat. Um Stop antes do envio não pode virar retomada
  por chat, e a edição não é repetida ao reabrir. Um pedido já submetido pode
  ter custo, mesmo se a pessoa parar ou não receber a imagem.
- **Fila e rascunho:** uma edição é um item separado, nunca parte de um lote
  de chat. Quando o turno anterior termina, a edição seguinte só assume depois
  da liberação do slot. Ao parar antes de salvar o turno, texto e anexo podem
  voltar juntos ao compositor vazio, sem misturar a foto com um novo rascunho.

### Verificação isolada e aceite no aparelho

A regressão inclui a legenda exata da captura, originais sintéticos com saída
PNG diferente, consentimento por operação, controles de custo e de revisão, o
corpo de referência no POST loopback, recusa sem novo envio, Stop antes da
fronteira e durante a gravação do PNG, e resolução do arquivo para renderização.
O teste de histórico com transporte loopback usa o decodificador dos registros
salvos: o original reabre no balão, mas não aparece no `image_url` de uma
requisição posterior para um modelo de visão. Um anexo comum continua a passar
como controle positivo.

O teste `ReferenceEditJourneyInstrumentedTest` conduz o envio no `ChatViewModel`,
o diálogo real, a gravação Room, a exibição pelo renderizador Markdown/Coil, a
fila com outro rascunho, Stop e reabertura em emulador isolado. Ele usa um retorno
sintético do editor, não a conta real. Compilar o teste não comprova que a imagem
foi exibida em um aparelho.

Para o aceite no Poco, somente após autorização e confirmação do pacote:

1. Deixe a **Seleção automática de modelos** ligada e o **Perfil da conversa**
   em Automático. Use a conta e o modelo cadastrados. Revise a autorização de
   imagem da Agnes se ainda faltar; não configure um Grupo de visão para editar.
2. Anexe o original e envie a legenda acima. Antes de aceitar, confira **Editar
   com referência**, o modelo e a conta da Agnes. Não amplie permissões de
   custo para conseguir rodar o teste. Só aceite o envio se estiver autorizado.
3. Confira se aparece a **nova imagem** na conversa, não texto ou um link sem
   arquivo. Reabra o chat e verifique se o original e o resultado ainda abrem.
4. Num pedido novo, negue ou pare no diálogo. Não deve sair resultado nem
   ocorrer retomada da edição. Para leitura, use outro pedido, por exemplo
   “Descreva a foto”, mantendo os controles de custo; uma recusa local é
   esperada se não existir uma rota autorizada para o payload multimodal.

Se bloquear, copie o diagnóstico pelo botão local. A seção `image_*` separa
perfil selecionado, planejado e usado; etapa, rota, aprovação e desfecho. O
campo `BOUNDARY_PASSED` não é prova de POST, recebimento ou fatura. Não envie
chave, logs brutos, foto privada ou dados de cobrança.

## Reincidência após a entrega (capturas #23–24)

- **O aviso #23 é local.** “Entender imagens anexadas” é a recusa do seletor de
  visão do chat quando não encontra um modelo autorizado para os pixels. Não
  é uma resposta do editor Agnes nem evidência de chave inválida. A captura
  não identifica o build instalado nem a origem ou os caracteres invisíveis
  do rascunho. `INSTALLED_BUILD=UNKNOWN`. O APK Test entregue antes da
  reincidência foi o de `297f1ff`; a entrega anterior permanece privada.
- **Reprodução no código anterior.** A legenda visível, sem formatação, foi
  selecionada para edição. Com um `LF` no final, o mesmo texto caiu em
  `CHAT/TOOLS/VISION` antes de ser salvo com a quebra removida. O envio em fila
  aplicava `trim()` antes da classificação; o botão do compositor passava o
  texto bruto. A origem compartilhada também desclassificava uma edição mesmo
  depois de a pessoa apertar Enviar: tanto o compartilhamento quanto **Mover
  para…** marcavam essa origem. Nenhuma dessas duas causas foi identificada
  com certeza no aparelho.
- **Correção.** Envio direto e fila classificam o mesmo texto: quebras de
  linha não confundem uma edição simples com leitura, mas uma segunda ação
  reconhecida numa nova linha ainda descaracteriza o pedido isolado. Uma foto
  compartilhada ou movida vale como anexo original após Enviar. Compartilhar
  por si só não autoriza envio. Falta de foto única, anexo misto, edição de
  mensagem antiga e resumo em andamento são tratados localmente para um
  pedido reconhecido; o rascunho não vira chat. Ao reabrir, uma linha antiga
  sem marcador com uma legenda de edição isolada e uma referência não é
  tratada como uma autorização nova: a foto continua visível, fora do
  histórico de inferência e sem Retry/Retomar daquele pedido. Isso não apaga
  cópias históricas nem reclassifica outras conversas.
- **Studio #24.** O exemplo com **Agnes Image 2.1 Flash** e `image` no corpo
  confirma a diferença entre editar com referência e ler a foto. O contrato
  exercitado é `POST /v1/images/generations`, com os bytes da única referência
  em `image`; não é `/chat/completions`. A alternativa de esquema existente
  só é possível após recusa explícita do campo. Timeout/envio incerto não
  causa repetição. Seleção de conta/modelo, restrições de custo e **Permitir
  uma vez** continuam obrigatórias conforme a política vigente. Este
  trabalho não usa a credencial da captura nem chama a Agnes real.

A primeira prova no emulador usava apenas o resultado simulado do seletor de
fotos e uma legenda em uma linha. A regressão da reincidência usa uma foto
sintética no recebimento de compartilhamento da tela, o botão **Enviar** e a
legenda do caso com quebras de linha. Também verifica fila, Stop, negação,
rascunho inválido, Room, renderização e uma pergunta de leitura separada.
O emulador é isolado: a prova de transporte/bytes não mede fidelidade da
edição na conta real. Para repetir o caso físico após confirmar um build
novo, faça **uma nova mensagem** com a foto, não “Repetir” na antiga; confira
se aparece **Editar com referência** e a Agnes, sem habilitar custo extra.

### Evidência desta correção

- No host, a mesma função de seleção do compositor foi extraída antes e depois
  com estados sintéticos de anexo/origem. Sem formatação, ambos escolhem edição.
  Com `LF` no fim ou uma foto compartilhada, o código anterior escolhe chat com
  visão e o corrigido escolhe edição. “Descreva a foto” continua em visão. Os
  testes de mídia, fila/histórico e transporte por loopback não tiveram falhas.
- A [verificação Android de `b3af600`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45069653907)
  passou; a entrega foi pulada. O [emulador do mesmo commit](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45069653876)
  confirmou as oito etapas da tela, inclusive aprovação única, bytes originais,
  resultado exibido, fila, Stop, negação, reabertura e leitura separada. Nesse
  ensaio, 5/6 testes passaram; o único que falhou foi a captura do teste de
  geração sem referência, depois de conferir o PNG salvo. `29821f1` ajusta só a
  captura daquele teste. Nenhuma execução usou a chave do Studio, enviou um
  APK ou testou o POCO.

## Reprovação física da `.5` (23/11/2026)

O proprietário reprovou o pedido de edição com anexo no POCO Test `1.0.9-tama.1-teste.5`, referência `196d171`. A frase “use a mesma modelo com a mesma roupa em outro ambiente” entrou em visão de chat, com **Rota: nenhuma**, sem apresentar a autorização de edição. O aviso não confirma POST, recusa do provedor ou tarifa. A [incidência crítica da Agnes](TAMA_V2_AGNES_INCIDENCIA_2026_11_23.md) registra a reprodução e a verificação técnica separadas do histórico de entrega e CIs. Não repetir no aparelho nesta rodada.
