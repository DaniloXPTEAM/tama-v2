# F1 do Pip: catálogo e lacunas de homologação

**F1 não homologada.** A referência de execução é `36b744c`, no [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7). A revisão usa o vídeo e os controles já aprovados do [convidado API 35](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45514779428) e preserva a [conferência do arm64 QA de `9b997ef`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45530273952). Não regrava o ensaio. Não muda player, marcha, banho, arte embarcada, regras de cuidado, avatares, perfil ou dados. Sem instalação física, distribuição ou merge. F2 a F4 não iniciadas.

As seções 1 a 4 documentam a revisão da prova existente. A [rodada seguinte](#5-rodada-de-contraste-e-arte-candidata) registra somente a comparação com cadência igual e a arte de revisão que não entrou no Android.

| Frente | O que ainda impede a homologação |
|---|---|
| **Arte e continuidade** | Sono do filhote; clipes próprios e transições de juvenil e adulto; ninho limpo, casca e sombra em camadas próprias. Os retratos por XP e o atlas composto do ovo não preenchem essas lacunas. |
| **Desempenho** | O custo adicional de conteúdo dinâmico na janela ainda mistura cadência, decode, upload e renderização. Falta medir os prazos de apresentação na cena real sem gravador e confirmar a fluidez no aparelho-alvo. |
| **Regras** | Aprovar incubação, crescimento e migração dos seis estágios; confirmar a saída do memorial para um único novo ovo. A política com relógio sintético não é regra do Test instalado. Ver [decisões separadas](TAMA_WORLD_F1_DECISOES.md). |
| **Teste físico** | Montagem local do candidato, conferência do pacote/assinatura e autorização para avaliar em instalação limpa no POCO. A montagem arm64 tem uma checagem própria no CI, só de empacotamento: não instala nem distribui. O fallback de API 26/27 carece de prova própria. Ver [roteiro do POCO](TAMA_WORLD_F1_POCO.md). |

## 1. Catálogo por idade, não por XP

A [matriz de mídia](../scripts/android/pip-f1-catalog.json) fixa o pack e os hashes auditados. O catálogo é de revisão, não um seletor de runtime. Ele separa a espécie `PIP_DRAGON`, a idade biológica e as seis faixas de XP. A prancha `CATALOGO_VISUAL_PIP.png` da entrega compara as referências existentes. Nenhuma referência foi promovida a nova arte ou usada para escolher a idade de um pet salvo.

| Idade | Repouso | Marcha | Alimentação | Banho | Sono |
|---|---|---|---|---|---|
| Filhote | `idle.webp`, com pôster `neutral.webp` | Rig derivado de `neutral.webp`, não clipe autorado | `eat.webp` | `bath.webp` e atlas derivado de saída | **Falta.** `DOZING` pede `SLEEP`, mas o pack não tem o clipe. O fallback é o pôster neutro. |
| Juvenil | Só referências legadas de XP, não arte final animada | Falta | Falta | Falta | Falta |
| Adulto | Só referências legadas de XP, não arte final animada | Falta | Falta | Falta | Falta |

Os três clipes aprovados continuam lossless RGBA, 320 × 320, âncora `(160, 312)`. São 45/57/57 quadros, 6.300/5.830/5.830 ms, respectivamente, com alfa parcial inclusive nas bordas/efeitos. `gait.json` referencia o SHA do neutro e a mesma raiz. Preservar olhos escuros grandes, bochechas rosadas, barriga clara, chifres, asas e corpo arredondado. A idade pode mudar proporções, não a espécie ou paleta. Não esticar o filhote para preencher juvenil/adulto nem usar arte de avatar. Antes de integrar, aprovar as imagens-mestras por idade, os cinco movimentos acima e os pontos de emenda. Salto, brincadeira e demais estados/saídas da [lista de mídia F1](TAMA_WORLD_REUSE.md) também não se tornam finais por estarem representados em rig ou fixture.

O lote aprovado local, a listagem da pasta de origem no Drive e as artes versionadas não apresentaram arquivo de sono, juvenil/adulto animado ou ninho isolado. Esta constatação vale para o material consultado, não para arquivos externos não fornecidos. Não havia alternativas na revisão daquele lote. As artes candidatas da nova rodada são peças separadas, ainda sem aprovação de integração.

## 2. Ninho: cenário independente, ninho ainda não independente

- `HabitatScreen` já desenha `HabitatRoomArt` antes do ator de incubação. O cenário não faz parte dos atlas. `HabitatEggActor` e o poster da instrumentação recebem um composto só, `egg.webp` ou `hatch.webp`, com ovo e trama do ninho juntos no mesmo quadro. Esse ramo não monta uma sombra independente para o ninho.
- Na faixa só da trama inferior, `(120,340)` a `(300,365)`, **2.566 a 2.967 de 4.500 pixels** mudam em cada um dos oito quadros seguintes de `egg.webp`, após excluir a borda entre células do atlas e comparar RGBA premultiplicado. O recorte tem transparência externa e o fundo pode trocar, mas a trama ainda varia com o ator. A prancha `NINHO_AUDITORIA.png` mostra a faixa e a composição offline com dois cenários reais.
- Para passar: receber recorte RGBA do ninho vazio com âncora de chão, casca/fraturas sem palha nem sombra de estúdio e uma sombra única separada. Se a borda deve ocultar a base do ovo, dividir o ninho em traseira e frente estáticas. Ordem: **cenário → sombra de chão → ninho traseiro → ovo/eclosão → borda dianteira**. Mover só o ovo no balanço e no pulinho; o cenário, ninho e sombra de chão ficam no mesmo lugar. Conferir a trama e a sombra com o ovo oculto, duas cores de fundo e a emenda para o filhote. Não inventar o que a casca esconde no atlas aprovado nem chamar a fixture de camada final.

## 3. Transições: o que a prova existente cobre

A revisão releu os **882 quadros** do [MP4 único de 36,75 s](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45514779428/artifacts/14977813507) e seus recibos, sem recaptura. Um componente de cor compatível com Pip apareceu em 882/882 quadros dentro do recorte do Habitat. As janelas de 0,48 s antes e depois dos cues de início/chegada de marcha e de entrada/saída dos cuidados não tiveram amostra vazia. É um indicador no export comprimido: não mede os pixels de apoio nem exclui um atraso entre quadros do arquivo. As maiores mudanças do componente durante o banho incluem a união/separação visual da banheira com o corpo, não uma medida de deslocamento de Pip.

| Emenda | Conclusão e limite |
|---|---|
| Repouso ↔ marcha | O trace gravado confirma as duas chegadas e o assentamento. O rig e o neutro usam a mesma âncora e não apareceu emenda vazia no export. Não comprova movimento contínuo entre todos os quadros apresentados. |
| Repouso ↔ comer | Primeiro e último quadro iguais ao neutro premultiplicado. Recibo de alimentação e retorno presentes. |
| Repouso ↔ banho | Mesmo neutro nos extremos. As sete poses de saída do atlas conferem com os quadros 50 a 56 do original. O trace prova callback nativo e âncora preservada; commit de quadro não é apresentação. |
| Volta interna do repouso | O último quadro de `idle.webp` não é igual ao primeiro: 20.498 pixels premultiplicados diferem. Isso não é quadro em branco e não justifica substituir o WebP. A suavidade desse loop e as entradas durante uma pose não neutra ainda pedem revisão. |
| Sono ↔ repouso e cuidados pendentes | **Não validado visualmente.** Sem `SLEEP`, o ator usa pôster. O botão Descansar recupera energia e oferece `SIT` (hoje o asset de repouso); não é prova de sono. Falta arte com entrada, repouso dormindo e saída e um ensaio focado nessas emendas. Não alterar a regra de descanso para mascarar a lacuna. |

O caso registrado é marcha de visita concluída antes de cuidar. A prioridade e fila visual existem, mas essa tomada não certifica toque durante o cuidado, sono durante visita, expandir/recolher ou recuperação de foco a qualquer momento. Quando houver o clipe faltante, validar só essas fronteiras novas, mantendo a mesma posição/pés, sem poster acordado entre elas, sem sobreposição de atores e sem repetir recibo, XP ou higiene.

## 4. Fluidez: somente a parte que ficou sem explicação

Releitura das [28 janelas sem gravação](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45514779428/artifacts/14977773569). O piso de jank da janela lisa já é conhecido. No controle quarto + RGBA estático, quase todo tick de 100 ms corresponde a uma amostra de janela. Com WebP nativo o `View.onDraw` externo segue perto de 40 por janela, mas o `FrameMetrics` recebe mais quadros (49–54 swangle, 67–68 SwiftShader): a rota animada não tem a mesma cadência do controle estático.

| Renderer | App CPU / amostra de janela, RGBA → WebP | p50 total WebP | p95 total WebP |
|---|---|---|---|
| swangle | 2,25–2,28 → 5,82–9,87 ms | 27,22–29,97 ms | 65,20–83,46 ms |
| SwiftShader | 13,00–13,13 → 13,63–13,82 ms | 18,68–18,81 ms | 33,60–34,75 ms |

Dividir CPU do processo pela contagem é só uma normalização, não atribuição por quadro. Em SwiftShader, boa parte da diferença de CPU bruta acompanha mais submissões; em swangle sobra um delta e uma cauda bem maiores, mesmo normalizando. `draw p50` do WebP ficou em cerca de 0,07–0,08 ms, mas `draw p95` em 5,05–9,16 ms. Não somar percentis de GPU/swap nem culpar só a CPU do decoder. A janela sintética nem usa o compositor Compose real; a preparação do clip excluída do intervalo de steady-state (1,96–5,33 ms para o idle nativo) não explica a cauda. O banho em `36b744c` recebeu callback após 6.296/7.417 ms sem/com REC, contra 5.315 ms na mídia: os ensaios não isolam o efeito do gravador nem o tempo de cada etapa. Não mexer no hold de saída por esse número.

Próximo contraste útil, **sem repetir a matriz**: mesmos pixels e cronograma de 100–300 ms do idle, com quadros RGBA pré-decodificados, contra o WebP nativo, mantendo cenário, viewport, renderer e o mesmo número de atualizações; medir separadamente troca de textura e preparo/latência do primeiro quadro. O controle pré-decodificado é temporário, não novo decoder do app. Se o excesso persistir no RGBA dinâmico, aprofundar upload/RenderThread e espera por composição; se ficar no WebP, ler as filas/fences do caminho nativo. Capturar `FrameTimeline`/RenderThread e verificar a cadência do Habitat real no POCO autorizado. Nada no export de 24 fps valida FPS do app.

## 5. Rodada de contraste e arte candidata

O [ensaio isolado `8f1893c`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45586665960/job/139109900743) executou o `idle.webp` nativo e um controle com as mesmas 45 poses RGBA e o mesmo ciclo de 6.300 ms. Sem gravação, duas janelas de 12,6 s por caminho e por renderizador, no mesmo View/cenário. A preparação dos PNG fica fora da janela. As sub-regiões VP8L e os PNG inteiros foram decodificados separadamente em memória. Um pbuffer mediu ligação de textura residente e `glTexSubImage2D` com leitura de confirmação, não o upload do HWUI.

| Renderizador | p95 de janela, RGBA → WebP | p95 GL offscreen, residente → atualização |
| --- | ---: | ---: |
| SwANGLE | 31,874–34,077 → 34,680–41,759 ms | 0,194 → 0,681 ms |
| SwiftShader | 19,363–19,548 → 23,378–24,104 ms | 0,098 → 0,259 ms |

A diferença de janela persiste com 89–90 amostras por fase, mas o teste não atribui todo o delta a decode ou upload. **Apresentação não verificada:** o extrator de `8f1893c` não associou DisplayFrames, e [a coleta por relógio de boot](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45590633704) recebeu zero eventos de FrameTimeline no SwANGLE. O job SwiftShader dessa execução parou na montagem. Na [tentativa com duas fontes](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45593273330), a montagem e o preflight passaram, mas a instrumentação não passou pelo gate nos dois renderizadores. Sem dados finais de tela ou de CPU do worker, não usar tempos de `FrameMetrics` ou fps de exportação como substituto. O controle também não avalia a cena Compose ou o aparelho físico.

A revisão externa `entregas/tama-world-f1/rodada-cadencia-e-arte/` contém a pose neutra candidata de juvenil e adulto, uma proposta de ninho em quatro camadas e três WebP de sono adaptados das poses aprovadas. Os arquivos ficam fora de `app/src`: nenhuma fase passa a usar nova arte, e a eclosão, o descanso e o memorial não mudam. Falta aprovação visual, clipes próprios para as duas idades e ensaios das novas emendas depois da aprovação. As [decisões de tempo e migração](TAMA_WORLD_F1_DECISOES.md) permanecem inativas.

## Verificação desta revisão

`python3 scripts/android/audit-pip-f1.py` reproduz a auditoria offline dos hashes, alfa, emendas, atlas e idades. Foram preservados o runtime, os WebP aprovados, a prova de `36b744c`, a marcha e a saída do banho. Os controles novos são exclusivos da instrumentação descartável x86_64. Resultados derivados e procedimentos ficam em `entregas/tama-world-f1/`, fora do Git; não incluem APK ou dados do usuário.
