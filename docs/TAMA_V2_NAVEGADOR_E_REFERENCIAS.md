# TAMA V2 Test: navegador interno e edição com referências

## O que mudou no editor

No Test, o compositor já aceitava a lista do seletor Android. A rejeição reproduzida no código vinha de três verificações unitárias: envio do rascunho, cópia do original e validação no editor. A inspeção local do Studio v4 confirmou entrada múltipla, PNG/JPEG/WebP de até 10 MiB por arquivo e envio das referências em uma lista, na ordem do Studio. A ausência de um teto no HTML não prova o limite do servidor. Este fluxo do app aceita **uma ou duas** fotos. O limite de 10.000.000 bytes por original nas rotas que não usam o contrato Studio 2.1 continua valendo.

1. No chat Test, toque em **Anexar → Escolher fotos e vídeos**. Confira `#1` e `#2` no compositor. O app segue a ordem exibida, não tenta adivinhar qual foto é a pessoa. Para usar uma foto do chat, abra-a e toque em **Usar como referência**. Uma seleção explícita pode ser acrescentada a outro anexo de imagem, sem substituí-lo.
2. Exemplos: “Crie um clone da modelo”, “Faça ela numa praia, mantendo a mesma pessoa”, “Crie uma imagem da modelo sentada no sofá” ou “Use a modelo da primeira imagem no cenário da segunda imagem”. No último caso, a pessoa deve estar em `#1` e o cenário, em `#2`. Também vale “foto #1” e “foto #2”. A grafia relatada “criar uma cone da modeo” é reconhecida como clone só com foto no rascunho. O texto enviado é mantido. A menção a uma segunda foto exige as duas, sem selecionar uma foto antiga por conta própria.
3. O diálogo mostra as referências na ordem de envio, modelo, tamanho efetivo e aviso de possível cobrança. **Permitir uma vez** autoriza uma edição. Negar, revogar, parar antes do envio ou perder uma referência não envia um subconjunto, não abre uma rota de visão e não dispara geração do zero. As verificações de modo, conta, custo e editor continuam valendo. Se o envio já ocorreu, parar não garante que ele possa ser desfeito.

Descrições de imagem e pedidos sem referência não recebem permissão de edição. O retorno de uma fixture sintética prova o fluxo até a imagem salva/exibida, não a composição, fidelidade da pessoa, tarifa ou funcionamento da conta na Agnes real.

## O que conta como navegação

A jornada `BrowserChatInstrumentedTest` parte do compositor, verifica a ferramenta `browser_use` no pedido de chat e executa `navigate` em um WebView Android. A continuação pede `get_readable` ou `get_text` pelo `tab_id` que voltou. O modelo de teste só devolve a resposta quando recebeu o texto de página no resultado correlacionado. A checagem da UI exige essa resposta, não apenas sucesso no cartão, título ou miniatura. O caso HTTP 404 não conta como documento lido.

- **Loopback**: site e modelo de teste no guest, egress IPv4/IPv6 bloqueado fora de loopback. Inclui URL explícita e busca sem URL com página de busca controlada. Não testa um buscador público nem a escolha autônoma de um modelo real.
- **HTTPS público**: a etapa opt-in `[tama-browser-public]` limita o túnel temporário a `pypi.org:443` no guest descartável. O próprio WebView estabelece TLS e lê o nome do pacote da versão 4.0.0 no [índice público Sample Project](https://pypi.org/simple/sampleproject/). O túnel só repassa bytes; o modelo permanece em loopback e sem chave real. A etapa não altera o navegador de produção, login, guardas ou o bloqueio de egress direto do guest.
- **POCO**: ambiente e versão instalada não identificados nesta rodada. Para confirmar no aparelho, registre versão, código e pacote em **Configurações → Sobre → Diagnóstico**. Em um chat com modelo autorizado para ferramentas, peça a leitura desse URL e confira se a resposta cita `sampleproject-4.0.0-py3-none-any.whl`, não só se abre a aba. A validação de edição real requer referências sintéticas e autorização de custo apenas no aparelho, sem compartilhar chave ou fotos pessoais.

## Evidência

A matriz de intenção e os testes host de transporte usam dados sintéticos e POSTs locais, com comparação byte a byte das referências e resposta. A jornada de dispositivo usa o contrato de retorno do seletor e o compositor real, mas não interage com a interface do seletor do fabricante. Inclui anexar uma segunda foto pela galeria do chat e verificar que edições enfileiradas recebem aprovações independentes e seguem a ordem de envio. O verificador do CI só conserva resultados sanitizados. Não há APK publicado nem alteração da entrega `.8-poco`, do Habitat ou da variante Normal.

### Rodada de verificação

- **Host:** a sonda de roteamento reconheceu as nove legendas de edição com anexo, inclusive a grafia relatada, preservando o texto. A suíte de intenção/continuação passou com 76 testes JVM e 4 testes DOM. A suíte de mídia não teve falhas em Test ou Normal. A reabertura verificou que as fotos de edições com uma ou duas referências ficam visíveis, sem entrar no histórico enviado ao modelo de texto no Test.
- **Pergunta dos animes:** a frase do relato ficou em `LEAN`/`CHAT`, sem oferta de navegador. Isso não reproduz o erro de transporte do POCO nem comprova que faltou internet.
- **Android:** [`14bc7b1`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45717326764/job/139566611711) montou os APKs e a instrumentação do Test e do Normal, mas a etapa do emulador terminou com código 1 sem produzir o recibo de dispositivo. Nenhuma jornada Android foi confirmada nesse run. A repetição usa a imagem API 35 pré-instalada e a reserva de disco do roteiro descartável usado no smoke do POCO. Isso não identifica a causa da falha do runner nem altera a rede do app.
