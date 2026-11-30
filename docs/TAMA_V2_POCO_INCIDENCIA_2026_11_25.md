# POCO: avaliação reprovada em 25/11/2026

**O proprietário não aprovou o chat nem o Habitat no POCO. A F1 segue sem homologação.**
A versão instalada não foi identificada nas capturas (`INSTALLED_BUILD=UNKNOWN`). O [run da
entrega privada `.8-poco`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45690174208)
fixa o APK entregue (`1.0.9-tama.1-teste.8-poco`, 531, fonte `00039bc`), não o APK que gerou
as capturas. A entrega e os 10/10 checkpoints históricos ficam registrados como passaram:
instalação limpa em guest API 35 com tradução ARM, chat sintético em loopback, navegação e
alimentação. O smoke não cobriu os cenários abaixo, atualização no telefone ou fluidez.

## 1. Edição da foto caiu em leitura de imagens

Com uma foto anexada, a legenda foi `duplique a modelo e faça uma identifca só lado dela`.
A tela mostrou **Entender imagens anexadas · Rota: nenhuma**, com avisos locais sobre autorização
automática e gratuidade. O cabeçalho mostrava NVIDIA NIM. Ele não identifica a rota de edição, e
o cartão não demonstra POST, resposta da Agnes ou cobrança.

No host, na fonte `00039bc`, `ReferenceEditIntent.select` devolveu `null` para a frase exata
com anexo. Quando esse pedido chega ao roteador de chat com imagem, ele requer visão.
O ajuste no Test reconhece a duplicação lado a lado como **edição com referência** quando a
mensagem já traz a foto. É uma regra estreita, com a grafia do relato, sem escolher foto antiga
nem converter pedidos de descrição em edição. A legenda segue intacta; a rota existente e a
aprovação individual antes do envio do original continuam obrigatórias. Não se liberou custo,
seleção automática ou um substituto para contornar o aviso.

**Para fechar:** no compositor do Test isolado, enviar a frase exata com foto sintética. Sem
editor elegível, informar a recusa de edição, não de visão. Com editor autorizado, verificar
zero POST antes de permitir ou se negado, um POST ao permitir e resultado visível no chat.
A sonda instrumentada de edição enfileirada agora usa a frase do relato; falta executá-la no Android.

## 2. Pergunta textual em Automático falhou

A mensagem `me mostra a lista dos mllhores animes desse ano` terminou com erro genérico e opção
de tentar de novo. Um dos prints mostra **Por que você parou?**. Isso não distingue falha de
configuração, transporte, limite ou interrupção. O cartão de visão do turno anterior não explica
o erro do turno de texto, e o cabeçalho não prova que um provedor recebeu a tentativa.

O roteador local tratou a frase sem novo anexo como `CHAT`, inclusive com o estado de roteamento
de um turno anterior de foto. Isso não percorreu o histórico real, o transporte nem uma pesquisa
atual. **Causa ainda em aberto.** Repetir a frase em chat limpo e no mesmo chat após foto sintética,
com fixture local e permissões inalteradas. Conferir qual caminho foi chamado, se houve requisição,
se anexos antigos interferiram e o diagnóstico do mesmo turno. Para a avaliação física, confirmar
a identidade e a última categoria/HTTP antes de atribuir o erro a modelo, conta ou cobrança.

## 3. Higiene abriu Cuidados e necessidades

O painel da captura mostra **Higiene · 100%** e energia 0. No código da entrega, a 100% o motor
recusava `wash`; o botão abria `STATUS` ao receber essa recusa com o pet ainda apto a cuidados.
O host confirmou essa condição com preferências em memória. Isso explica a abertura do painel
sem implicar que um banho, uma gravação ou o player falharam.

No ajuste local, a 100% o botão informa **Seu pet já está limpo**, sem abrir o painel, reiniciar
a animação ou mudar o instante da última limpeza. Abaixo de 100%, só um banho gravado dispara o
banho visual e o aviso de sucesso. Um banho indisponível ou que não pôde ser salvo dá feedback
no próprio Habitat. O painel permanece acessível pela faixa de status. Não há XP, mudança de
energia, de prazo para alimentar ou de regras do ciclo. Os testes instrumentados agora conferem
banho válido e segundo toque a 100%; falta executá-los no Android.

## 4. Pendência de arte: refazer a animação do Habitat

**A animação montada com as imagens como quadros foi rejeitada. É preciso produzir uma nova
animação do Pip para o Habitat.** A aprovação anterior de imagens/arquivos, o contraste de pixels
no smoke e os números do emulador não aprovam como o Pip se move no app. A causa dessa reprovação
é a avaliação visual do proprietário; não se mediu uma queda de cadência nesse relato.

- Revisar o Pip em movimento, preservando identidade, proporções e escala entre as poses. Animar
  repouso, marcha, alimentação e banho com poses e tempos próprios, não com retratos alternados.
- Na marcha, alternar apoio das patas, transferir peso e manter contato coerente com o chão e a
  sombra, sem arrastar o recorte. No cuidado, mostrar entrada, ação, saída e volta ao repouso sem
  saltos de posição, bordas instáveis ou quadros que troquem a anatomia do Pip.
- Revisar primeiro clipes em movimento com o proprietário. Depois avaliar no Habitat real, na
  vista normal e ampliada, e conferir pausa/retorno e redução de movimento. Medir cadência em
  janelas separadas da gravação. Nem um GIF isolado nem uma medição substitui o aceite visual no app.

O pack antigo não foi trocado. Não houve nova arte, montagem ou distribuição de APK, conexão ao
POCO ou avanço para F2–F4 nesta incidência.

## Evidência local e próxima conferência

As verificações focadas passaram no host: 28 casos JVM de roteamento e lógica do pet (preferências
simuladas nos casos de persistência) e a suíte de mídia com fixtures e loopback nas duas variantes.
Isso não é execução de Compose no Android. Uma asserção estática de `model_use` sobre a linha
do cliente OpenAI falhou também na base `00039bc`, com teste e transporte idênticos; ficou fora
desta correção. Os sete hashes do recibo histórico da `.8-poco` continuam válidos.

Para identificar o build, basta versão, `app_version_code` e `application_id` em **Configurações →
Sobre → Diagnóstico**. Se o erro textual reaparecer, copiar o texto de [`/diagnostico`](TAMA_V2_DIAGNOSTICO.md)
no mesmo chat logo depois, antes de reenviar ou limpar, e só compartilhar o texto sanitizado.
`UNAVAILABLE` não identifica a causa. Não pedir foto particular, chave, captura das configurações
ou log bruto. Não é necessário reinstalar, alterar permissões, liberar cobrança ou repetir uma
edição que possa já ter sido enviada.
