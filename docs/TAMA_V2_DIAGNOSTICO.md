# Diagnóstico local no Android

O comando exato `/diagnostico` (ou `/diagnóstico`) abre uma prévia no chat, sem enviar
uma mensagem ou chamar o modelo. Em **Configurações → Sobre → Diagnóstico** há outra
entrada: ela funciona sem abrir uma conversa. Somente o botão **Copiar diagnóstico**
da prévia grava o texto na área de transferência; nada é enviado automaticamente.
Confira o conteúdo antes de colar, pois aplicativos que tenham acesso à área de transferência
podem ler o que for copiado.

O formato `TAMA_DIAGNOSTIC v1` é uma lista fechada: versão e tipo da instalação, ID conhecido
do aplicativo, API Android, arquitetura conhecida do processador e, quando aberto pelo chat,
perfil selecionado, último perfil usado, estado de resposta/compactação e categoria/código HTTP
da última falha capturada desde que o chat foi aberto. `UNAVAILABLE` significa indisponível;
`OTHER` é outra categoria conhecida, não uma mensagem de erro. Na tela Sobre não há estado de
chat, então esses campos ficam indisponíveis. O perfil `AUTO` é a seleção automática; o último
perfil (`LEAN`, `BASIC` ou `FULL`) é o que o roteador usou, não uma confirmação de sucesso.

O relatório **não inclui** conteúdo de conversa, chave ou credencial, nome de modelo ou provedor,
endereço/endpoint, identificador de conta, caminho de arquivo, texto de erro, log ou ID do aparelho.
Ele não faz verificação de rede nem representa a configuração completa do app. A falha é guardada
apenas em memória e esquecida ao limpar o chat; nem todo tipo de falha tem categoria ou HTTP.

## Elegibilidade da última seleção de imagem

No Tama V2 Test, quando a seleção automática de visão ou edição é alcançada, `image_lane`
identifica a modalidade e `image_selection_needs` diz o que ela exige. A edição pede
`REFERENCE_EDIT`, não `VISION`. `image_selection_C…` atribui a cada entrada um filtro decisivo
(`gate`), o que não ficou confirmado para aquele pedido (`missing`), o consentimento automático
naquela modalidade (`approved`) e a evidência de custo (`price`). `DOCUMENTED_CHAT` descreve
somente a evidência textual. `DECLARED_IMAGE` é a declaração já cadastrada para a rota exata de
imagem, não uma verificação de cobrança ou do plano da conta. `PAYMENT_REQUIRED` é uma recusa
registrada na conta/rota, não uma inferência pelo nome do modelo.

`C1`, `C2` etc. são posições daquela seleção, não identificadores que atravessem tentativas.
A seção mostra até 12 entradas, incluindo a escolhida se houver. O total é das entradas após
os filtros de escopo (por exemplo, editores Agnes não entram em visão de chat); não é a lista
inteira de Provedores. A prévia mostra, separadamente e só no aparelho, os IDs de modelo e
rótulos de conta correspondentes. **O botão não copia essa lista de nomes**. Prefira enviar o
texto copiado, revisado, a uma captura da prévia ou dos ajustes de provedor.

`image_selection_selected=NONE` significa que não houve vencedor naquela seleção. Uma escolha
ou consentimento automático não equivale à aprovação individual de uma edição, nem a envio.
`image_dispatch=NOT_SENT` é a recusa local da rota de imagem observada, não um extrato da
conversa; `BOUNDARY_PASSED` indica passagem pelo último guarda, não recebimento ou cobrança.
`IMAGE_SAVED` registra o resultado salvo. Na visão nativa, chegar ao transporte pode deixar
`image_dispatch=UNAVAILABLE`, pois o relatório não conta os POSTs. `last_error_http` é separado
dessa decisão e pode pertencer a uma falha anterior. Sem `image_selection_*`, não há seleção
registrada para atribuir a um modelo (por exemplo, recusa anterior à seleção ou build anterior).

## Roteiro futuro de teste no celular

**Suspenso até concluir o [portão pré-aparelho do Planner](TAMA_V2_MATRIZ_ANDROID_QA.md#portao-pre-aparelho).**
Não coletar diagnóstico agora. As etapas abaixo também exigem autorização específica e uma entrega
privada combinada.

**Ainda não há APK novo disponível para esta rodada.** O antigo artefato paralelo foi removido,
mas há outros artefatos históricos de APK ou instrumentação ainda não expirados no GitHub; eles
não são uma entrega deste estado e não foram baixados ou removidos nesta revisão. Não use
instruções anteriores de download público. A forma de entrega deve ser combinada em particular
antes de instalar qualquer arquivo.

1. Quando receber o APK paralelo por um meio privado combinado, confira o pacote e a assinatura.
   Uma compilação posterior pode ter outra assinatura debug e talvez não atualize a instalada;
   se o Android recusar, pare e informe o problema. Não desinstale nem limpe nenhum app ou dado.
2. Abra **Tama V2 Test**, não o aplicativo normal **TAMA AI**.
3. Vá em **Configurações → Sobre → Diagnóstico** e confira a prévia.
4. Toque em **Copiar diagnóstico** e cole em uma nota privada: o formato atual não deve conter
   conversa, chave, endereço ou log.
5. Abra um chat, digite somente `/diagnostico` e toque em Enviar; a prévia deve aparecer sem uma
   mensagem nova no chat.
6. Copie novamente, confira o texto e só compartilhe se concordar. Conte também se alguma etapa falhou.

O APK paralelo se destina a Android 8 ou superior em aparelho arm64-v8a; ele tem dados privados
separados, mas mídia exportada em pastas públicas pode ser compartilhada e links `tama://` podem
abrir o seletor do Android. A instalação e a compatibilidade de assinatura no Poco não foram verificadas.

## Identidade e limites de verificação

A referência para a identidade TAMA anterior à variante de teste é `d2ed0d5`, não o início da
branch. Nessa referência, o normal já era `ai.tama.assistant` / `TAMA AI`, com o ícone TAMA.
O código de Gradle mantém as configurações normais de debug e release e acrescenta apenas o
build type `tamaTest`, com sufixo `.tamav2test`, rótulo `Tama V2 Test` e assinatura debug. O
manifesto principal e os recursos de ícone também permanecem iguais àquela referência; apenas
textos de diagnóstico foram acrescentados aos recursos de idioma. A verificação de fonte não
prova a assinatura da instalação de uma pessoa nem o comportamento no seu aparelho.

Em comparação com o `main` original `154f076f`, o trabalho anterior da branch **já havia mudado**
o ID de `io.github.nanomuse.app` para `ai.tama.assistant`, o nome de nanoMuse para TAMA AI,
a versão/código, o link profundo e recursos de ícone. Não se deve afirmar que a identidade é
igual àquele `main`. As configurações pessoais da instalação normal não são copiadas para a
variante paralela.

As inspeções históricas de CI compararam o APK paralelo ao debug normal e, separadamente,
o release normal com uma chave debug temporária. Essa inspeção não produz um release de
produção nem compara certificados com um celular. Ela também não valida as mudanças atuais:
a execução de build, unitários, teste de diálogo no emulador, smoke completo e teste no Poco são
provas distintas. O template sem upload preparado para uma possível verificação futura permanece
inativo e não foi executado.

## Limite de privacidade dos outros registros

O formato fechado da prévia acima é diferente dos logs e relatórios gerais. Na variante paralela,
alguns registros de shell, socket, pré-validação de ferramentas e geração de títulos foram
reduzidos para não registrar, nesses pontos, comandos, argumentos, títulos ou erros detalhados.
Isso é uma mitigação localizada, não uma auditoria completa: `AppLogger` também pode capturar
stdout, stderr e logcat, e outros componentes podem registrar texto privado. A saída normal de um
comando continua disponível ao seu chamador.

**Não suponha que um log ou relatório de falha geral esteja livre de conversa, credenciais,
endereços ou outros dados.** Revise qualquer arquivo antes de compartilhá-lo. No momento,
`model_use` no paralelo evita retries com `record=false`, o que também omite o registro de turnos
pelo wrapper `OwnTurns`; a preservação desse registro continua pendente. A sessão recebida pelo
socket vem do ambiente do processo convidado: rejeitar IDs com travessia de caminho não comprova
que o ID pertence à conversa e não garante que Stop alcance um registro tardio.


## Recorrência do POCO: edição com referência e Teste rápido

No APK `7d48c2e`, o Teste rápido de imagem aplicava o veto geral de custo antes de
resolver a rota, e depois usava o gerador OpenAI genérico. O compositor não
reconhecia “recria a imagem com a modelo em pé e usando biquíni”, então entrava
em visão. Isso não demonstra erro HTTP nem problema de chave na Agnes.

- No TAMA V2 Test, abra o modelo salvo e toque em **Testar geração de imagem**.
  Abrir o Teste rápido não inicia o teste de imagem. O Teste rápido usa o ID
  exato da entrada, sem mudar o modelo selecionado em Criar imagens.
- Para editar, anexe a referência e diga o que quer mudar. Não é necessário um
  modelo de visão. Se continuar a edição em outro turno, indique a referência
  anexando-a novamente: o app não escolhe nem envia automaticamente fotos do
  histórico. Pedidos de descrição, interpretação e leitura continuam em visão.
- Em Automático, o modelo de edição ainda precisa da aprovação separada para
  imagem. Para gerar, editar ou usar o Teste rápido com o Agnes Image 2.1 Flash
  na rota oficial do TAMA V2 Test, o filtro **Só grátis** do chat e da importação
  pode ficar ligado. **Permitir uma vez** autoriza um POST do modelo e da operação
  exibidos, com aviso de possível cobrança. Negar não envia. Um turno que exige
  gratuidade comprovada continua sujeito a essa exigência. O ajuste não libera
  o shell, a Agnes 2.0, outros provedores nem o aplicativo Normal.
- Os pedidos conservam o ID e vão para `POST /v1/images/generations`. Para
  edição nativa com 2.1 Flash, o app usa o modo alternativo do Studio v4: `image`
  na raiz e `extra_body.response_format` com valor `url`. A edição consentida da
  [Agnes 2.0 Flash](https://wiki.agnes-ai.com/en/docs/agnes-image-20-flash)
  conserva a forma documentada, com `image` em `extra_body`. A aprovação de um
  POST não permite sondar outro esquema nem tentar outro modelo. Um GET sem chave
  para baixar o resultado não é um segundo POST. O trial anunciado não prova o
  preço da conta nem o resultado da operação.
- O diálogo de referência informa o tamanho enviado. O Studio oferece cinco
  presets; por exemplo, 9:16 usa 576 × 1024. O app salva o resultado sem forçar
  essas dimensões. `429` indica limite, não pagamento. Se a API informar uma
  espera válida, o app a exibe sem repetir a solicitação.
- O chat mostra a operação, a rota quando escolhida, o motivo e o próximo
  ajuste. Abra `/diagnostico` para ver a decisão por candidato. Não repita uma
  operação que pode ter sido enviada sem primeiro verificar o resultado e o
  consumo na conta. O filtro e as permissões não são limites de fatura.

A instrumentação usa retrato sintético e transporte HTTP restrito ao loopback.
Ela não verifica a chave, o preço ou a resposta real do plano da Agnes, nem
substitui o aceite no POCO. Os rótulos de gratuidade da antiga Rodada 4 eram
históricos e não servem mais como evidência para autorizar imagem.
