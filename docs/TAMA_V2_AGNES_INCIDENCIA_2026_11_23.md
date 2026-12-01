# Agnes Image 2.1 Flash: homologação física reprovada

Para a revisão posterior que suporta duas fotos, veja [navegador e referências](TAMA_V2_NAVEGADOR_E_REFERENCIAS.md). Esta página registra o comportamento e os testes da rodada anterior.

**Incidência crítica aberta.** Relato do proprietário de 23/11/2026, POCO Android, TAMA V2 Test `1.0.9-tama.1-teste.5`, referência [`196d171`](https://github.com/DaniloXPTEAM/tama-v2/commit/196d171). A evidência física prevalece sobre os CIs anteriores: o cenário abaixo não foi aprovado e não há prova de envio à Agnes.

## Cenário exato relatado

Enviar uma imagem anexada pela conversa, com este texto, sem reformulação:

> use a mesma modelo com a mesma roupa em outro ambiente

Resultado: **Entender imagens anexadas · Rota: nenhuma**. O app voltou a pedir gratuidade confirmada e permissão automática de candidatos de visão. O teste isolado deve usar o caminho normal de anexo e envio do compositor, com um PNG sintético no lugar da foto particular. Não usar a ferramenta de edição direta como substituto dessa entrada.

| Falha | Observação | Resultado necessário |
|---|---|---|
| F01 | Transformação com referência caiu em leitura/visão. | Classificar a frase exata como edição com referência. Pedidos para ler, descrever ou interpretar continuam em visão. |
| F02 | Exigiu gratuidade confirmada no fluxo de visão. | Depois de escolher a edição Agnes autorizada, não voltar ao filtro genérico de visão ou de gratuidade. Isso não autoriza outros modelos, leitura de imagens ou operações pagas sem consentimento. |
| F03 | O diálogo específico e o editor não foram alcançados. | Selecionar `agnes-image-2.1-flash`, solicitar autorização para enviar a referência original e, após permitir, exibir o resultado na conversa. Nenhum envio sem autorização. |

## Causa reproduzida e correção limitada

O código da `.5` devolveu `null` em `ReferenceEditIntent.select` para a frase exata com anexo de imagem. “Use” era reconhecido diante de *foto/imagem/referência*, não de *a mesma modelo*. A regra de manter a pessoa não cobria a mudança de ambiente. Sem essa intenção, `nmSendMessage` deixava o turno cair no chat com anexo, onde se aplicam os filtros de visão. Isso reproduz o desvio de seleção, não revela estado da conta ou envio no POCO.

A regra no **Test** passou a reconhecer a ação de pôr a mesma pessoa em um cenário diferente, com ou sem a instrução de manter a roupa, quando a própria mensagem traz a imagem. A legenda vai intacta ao editor de referência existente. Pedido só de descrição, leitura, pedido misto, negação, falta de referência nova, automação e variante Normal não ganham esse desvio. Não houve modificação do seletor de provedores, do filtro de gratuidade, do diálogo, do transporte nem das regras de envio do Studio.

No host, a frase exata passou de `CHAT_WITH_IMAGE` na `.5` para `REFERENCE_EDIT`, com controles de leitura preservados. O caso JVM de HTTP local atravessou a seleção simulada e o cliente real: sem aprovação, zero POST; com aprovação, um POST ao loopback, ID e PNG exatos, `image` na raiz e `extra_body.response_format="url"`. O resultado virou um PNG separado referenciado na conversa, sem liberar as permissões gerais de custo ou mudar o filtro de chat.

## Verificação instrumentada

A fixture abre **Anexar → Escolher fotos e vídeos** no compositor, entrega um `content://` com PNG sintético ao callback real e envia a legenda pelo botão da conversa. Só a resposta do seletor de sistema é simulada; não se injeta o anexo diretamente na VM nem se chama a ferramenta fora do chat. O relato físico não identifica origem ou formato do arquivo, então a fixture não tenta adivinhar esses detalhes. O mesmo caminho de anexo é usado no controle de leitura. Os marcos `COMPOSER_SETTING_EDIT` e `COMPOSER_SETTING_DENIAL` verificam diálogo de envio do original, um POST ao permitir, zero POST novo ao negar e pixels do resultado no chat. A execução no emulador é evidência distinta da prova JVM.

[Candidato `6ff4883`, CI Android isolado `45272109691`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45272109691), job `138034312263`: **7/7 testes passaram**, incluindo leitura pelo compositor, edição da frase exata, negação e chat Normal. Os dois APKs de depuração e suas instrumentações foram conferidos no guest descartável Android 15 `x86_64`. A cerca IPv4/IPv6 foi confirmada antes e depois. Foram verificados oito PNGs sintéticos, incluindo `reference-setting-result.png`; zero artefatos retidos no CI.

| Critério da regressão | Evidência no candidato |
|---|---|
| Intenção de edição com referência | A legenda exata gerou um turno de referência pelo botão Enviar; a operação ficou em `REFERENCE_EDIT`. O controle de leitura continuou em `AUTOMATIC_VISION`. |
| Editor exato | A seleção Auto escolheu `agnes-image-2.1-flash`, sem usar visão ou o modelo de chat. |
| Autorização | O diálogo mostrou o envio do original uma vez e o ID exato. Zero POST antes do consentimento e na nova tentativa negada. |
| Original e contrato | Um POST ao permitir, somente em loopback, com PNG byte a byte, `image` na raiz, `extra_body.response_format="url"` e `n:1`. |
| Custo | Preço continuou não confirmado, filtro de chat ligado na conta Agnes e permissões genéricas de custo desligadas. A autorização individual foi exigida. Isso não prova preço zero. |
| Exibição | O teste viu os pixels da nova cena no chat, e a captura foi validada no runner. |
| Isolamento dos outros fluxos | Nenhum arquivo de provedor, transporte, custo ou visão foi alterado. Passaram controles da leitura e do Normal no Android, e as suítes de mídia e transporte com fixtures no host. |

Pip/Habitat é uma frente separada. Nada foi enviado à Agnes real, instalado no POCO ou distribuído para esta incidência. A `.5` continua fisicamente reprovada; um resultado sintético não é nova homologação.

## Política da atualização Test

Os pedidos diretos de geração, edição com referência e teste rápido das rotas oficiais Agnes 2.1 e 2.0 não precisam de comprovação de gratuidade antes do envio. O aplicativo preserva a seleção exata, os limites do contrato e a confirmação individual. Na edição, a confirmação é para enviar a foto original; negar ou perder a autorização não envia os pixels. Aprovar não altera as preferências de custo, de importação ou do chat.

Uma recusa explícita de pagamento da API encerra a tentativa, sem repetição nem troca de modelo. Uma tentativa nova exige nova confirmação e resposta, mesmo após uma recusa anterior. Limite de uso, falta de credencial, falha de rede e ausência de imagem não são cobrança. Não há garantia de preço zero. As restrições de ferramentas em turnos gerenciados, do CLI e de outros provedores continuam separadas.

### Verificação e entrega da `.6`

- Fonte [`daedf8e`](https://github.com/DaniloXPTEAM/tama-v2/commit/daedf8e4e28079570a59bb9932a63b0019010c35). No [Android isolado](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45281261347), 7/7 passaram. A edição com a legenda exata e o Teste rápido usaram respostas sintéticas. Houve zero POST ao negar, um por autorização e retorno de imagem com preço desconhecido. O Teste rápido separou a resposta HTTP 402 de uma falha de imagem e permitiu uma nova tentativa após nova autorização, sem repetir a tentativa recusada.
- A primeira verificação Android geral terminou durante a resolução de dependências/compilação, sem erro localizado no código. O [build de entrega](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45281974376) compilou a mesma fonte, passou 94 testes JVM focados (1 ignorado) e conferiu o pacote `ai.tama.assistant.tamav2test`, arm64-v8a, versão `1.0.9-tama.1-teste.6` (530) e o mesmo certificado da `.5`.
- O APK de 72.055.861 bytes foi entregue em pasta de acesso exclusivo do proprietário. O SHA-256 armazenado no Drive bateu com o do APK verificado: `e74abf7746f4aa162e49d9402ce87f8f825390d12f8f17f456e3facfa27e4b7b`. Sem artefato de APK no GitHub e sem link público.

Nenhuma requisição à Agnes real ou instalação no POCO foi feita aqui. A `.6` está disponível para teste físico, não homologada.

## Novas evidências do POCO: roupa e edição de mensagem

As duas capturas novas não identificam a versão instalada. Nenhuma mostra resposta da API Agnes ou comprova recusa da chave, cobrança ou falta de saldo:

| Captura | Legenda | Bloqueio local |
|---|---|---|
| 26 | `mantenha a mesma modelo use só a roupa  para saia branca e top` | A construção sem pontuação não era reconhecida como troca de roupa. A conversa tentou selecionar visão e exibiu as restrições dessa rota. |
| 27 | `mantenha a mesma modelo e faca ela em pé de saia branca e top` | A legenda já era reconhecida como edição. O modo de substituir uma mensagem anterior bloqueava o envio antes de verificar a foto do compositor. |

No Test `1.0.9-tama.1-teste.7`, a troca de roupa com foto anexada segue para **Editar com referência**. Ao editar uma mensagem de chat, o compositor avisa quando **Enviar** vai acrescentar uma edição de foto em vez de substituir o histórico. Só usa a foto visível no rascunho; não busca imagem no histórico. Se não puder copiar o original, mantém o rascunho. Não houve mudança no filtro de chat, na seleção de visão para leitura ou no custo. O original continua exigindo confirmação individual antes de sair do aparelho.

O teste com a chave do usuário é uma etapa distinta. O teste anterior usou chave fictícia; a chave compartilhada anteriormente deve ser revogada e a substituta cadastrada apenas no aparelho, não no chat nem no CI. O **Teste rápido** na entrada Agnes verifica geração com a conta salva, não edição com foto. Para validar a edição, use uma imagem de teste e confira o nome do modelo e o aviso de possível cobrança no diálogo. Não reenvie automaticamente após erro.

### Verificação e entrega da `.7`

- No host, a legenda de roupa passou de visão para edição e a guarda da mensagem anterior passou de bloqueio para envio local com uma foto. Permaneceram os controles de leitura, negação, pedido misto, rascunho sem uma única foto e variante Normal.
- A primeira instrumentação confirmou a roupa e parou no gesto para abrir o menu da mensagem anterior, antes de enviar a segunda legenda. A repetição começou pela ação de produção `editMessage`, que restaura o anexo real da mensagem persistida. Digitação, Enviar e confirmação continuaram no `ChatScreen`; não se injetou o anexo do rascunho de edição.
- [Emulador isolado 45294216834](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45294216834), fonte [`2e6e458`](https://github.com/DaniloXPTEAM/tama-v2/commit/2e6e458c560e2b5126770d37d552e1eb0f817819), **7/7 testes**. Marcos `COMPOSER_REPORTED_WARDROBE`, `EDIT_MODE_DENIAL_NO_UPLOAD` e `EDIT_MODE_APPENDS_WITH_VISIBLE_PHOTO` passaram. Comprovaram zero POST antes de permitir e ao negar, um POST por aprovação para `agnes-image-2.1-flash`, legenda e bytes originais, nenhuma chamada de chat/visão nesses envios e mensagens anteriores intactas no banco.
- [Build assinado 45294341310](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45294341310): **95 testes JVM passaram, 1 ignorado**. Pacote `ai.tama.assistant.tamav2test`, ABI `arm64-v8a`, código 530 e mesmo certificado da `.6`. O Drive confirmou acesso só do proprietário, download habilitado, tamanho de 72.059.497 bytes e SHA-256 `4aefa9447a54873f4f04d63c1e8ecf1265da9b9f6ad5a8aa77498a1b90023137` iguais ao binário verificado. Sem APK publicado no GitHub. Instalar como atualização do Test, sem desinstalar nem limpar dados.

O resultado confirma o caminho do app com foto, credencial e resposta sintéticas. Não confirma a chave do usuário, o preço da conta, o resultado visual da Agnes real ou a homologação no POCO.

## Continuidade da última imagem e as perguntas da captura 28

A captura mostra as perguntas `não consegue editar a última imagem ?` e `pq ainda precisa confirmar preço desse modelo ?` recebendo **Entender imagens anexadas · Rota: nenhuma**. Não identifica a versão instalada nem HTTP, preço ou cobrança da Agnes. O teste de base no host reproduziu que nenhuma das duas legendas pedia visão, mas a seleção automática adicionava `VISION` ao examinar pixels de mensagens anteriores. Também reproduziu que `use a mesma modelo com a mesma roupa em outro ambiente` exigia anexo no compositor para entrar no editor.

- No código candidato, as duas perguntas recebem uma explicação local, sem consultar o modelo. Aprovação para seleção automática é diferente de preço confirmado; evidência de chat textual gratuito não torna leitura nem edição de imagem gratuitas.
- Um pedido de mudança, como **“Coloque a mesma modelo em um café”**, pode usar a última imagem identificável do mesmo chat: um anexo salvo ou uma saída local registrada pelo app. O rascunho com uma única foto explícita tem precedência. Se houver duas fotos na última mensagem, arquivo ausente ou referência a outra foto, o app pede para selecionar, não recua para uma foto mais antiga. Para uma saída antiga sem registro, abra a imagem no chat e toque em **Usar como referência**. Markdown por si só não escolhe a foto.
- O diálogo de uma edição reaproveitada mostra a miniatura dos bytes daquele pedido. Uma edição na fila mantém a foto selecionada no momento do envio. Continua sendo preciso conferir a rota/modelo e tocar **Permitir uma vez** se aceitar possível cobrança. Nenhuma ampliação de autorização, fallback para geração sem foto ou reenvio automático foi introduzida.
- Nas chamadas de chat, pixels anteriores não transformam uma pergunta de texto em visão. A leitura de uma foto enviada no pedido atual continua passando pelas checagens de visão e custo. Uma descrição da última imagem sem anexo recebe orientação de leitura, não um upload implícito.

### Verificação do candidato

- Fonte [`d609272`](https://github.com/DaniloXPTEAM/tama-v2/commit/d609272b03b810db4b4a6fb70299fe549f9fbf59). Host: 69 testes de intenção/visão e 4 de DOM passaram; os conjuntos de mídia e serialização passaram sem falhas, com os casos exclusivos de cada variante isolados. O teste de fio confirma que a projeção do turno atual mantém o texto anterior e retira o `image_url`, mesmo em uma rota capaz de receber imagens. 50 checagens de integração estática passaram.
- [Verificação Android sem publicação](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45307699770): montagem Test e Normal, identidades isoladas, testes JVM e compilação da instrumentação passaram. Nenhum artefato publicado.
- [Primeiro emulador](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45307699747): 3 de 7 testes passaram. O cenário principal chegou ao envio único, mas a verificação de pixels falhou antes dos novos casos; outros testes de imagem e a primeira leitura do clipboard também falharam. Não é evidência de continuidade.
- [Nova execução no Android 15 isolado](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45310113930/job/138163427027), `1f9507d`, mesma fonte Android de `d609272` com a tela do emulador mantida ativa: **7 de 7 passaram**, com rede restrita ao loopback e zero artefatos. As duas perguntas e o anexo novo ausente geraram zero POSTs adicionais. Depois de reabrir o chat, a prévia correspondia à imagem local; a única aprovação gerou um POST com modelo, legenda e bytes esperados. A fila reteve a foto original mesmo depois de outra saída, e negar ou tocar em Stop antes do envio não gerou POST. A [execução Android paralela desse SHA](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45310113973) parou na montagem do Test; as anotações não confirmam a causa. A montagem do emulador incluiu Test e Normal, e o build Android anterior passou no mesmo código do app.
- Os oito novos textos estão nas 17 localidades do app; inglês e PT-BR não mudaram após o emulador. Não foi entregue APK para este candidato. POCO, preço real e fidelidade da modelo na Agnes real continuam sem validação independente.
