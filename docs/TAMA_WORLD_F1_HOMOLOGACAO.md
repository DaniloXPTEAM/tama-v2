# F1 do Pip: catálogo e lacunas de homologação

**F1 não homologada.** O proprietário rejeitou a animação do Habitat ao avaliar o POCO.
Refazer e aprovar o movimento no app é requisito de aceite, independente da correção de Higiene
ou da medição de cadência. Ver [incidência de 25/11/2026](TAMA_V2_POCO_INCIDENCIA_2026_11_25.md).
F2 a F4 não iniciadas.

A referência histórica de execução é `36b744c`, no [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7). A revisão usa o vídeo e os controles do [convidado API 35](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45514779428) e preserva a [conferência do arm64 QA de `9b997ef`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45530273952). Esses ensaios não homologam a animação no POCO.

As seções 1 a 4 documentam a revisão da prova existente. A [rodada seguinte](#5-rodada-de-contraste-e-arte-candidata) registra somente a comparação com cadência igual e a arte de revisão que não entrou no Android.

| Frente | O que ainda impede a homologação |
|---|---|
| **Arte e continuidade** | Refazer a animação atual do Pip para o Habitat e aprová-la em movimento. Também faltam sono do filhote, clipes próprios e transições de juvenil e adulto, ninho limpo, casca e sombra em camadas próprias. Os retratos por XP e o atlas composto do ovo não preenchem essas lacunas. |
| **Desempenho** | Decode, atualização explícita de textura, composição e apresentação foram medidos no contraste controlado do Test x86_64. Falta confirmar os prazos e o custo no Habitat real, inclusive upload HWUI, e a fluidez no aparelho-alvo. |
| **Regras** | Aprovar incubação, crescimento e migração dos seis estágios; confirmar a saída do memorial para um único novo ovo. A política com relógio sintético não é regra do Test instalado. Ver [decisões separadas](TAMA_WORLD_F1_DECISOES.md). |
| **Teste físico** | O teste do proprietário reprovou a experiência atual; o build instalado não está identificado. Uma futura rodada precisa de versão e assinatura conferidas, autorização para testar e novo aceite em aparelho. O fallback de API 26/27 carece de prova própria. Ver [roteiro do POCO](TAMA_WORLD_F1_POCO.md). |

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

A diferença de janela com 89 a 90 amostras não atribui todo o delta a decode ou upload. A primeira coleta não associou DisplayFrames. Em [45590633704](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45590633704) só o SwANGLE concluiu as janelas, sem cobertura. Em [45593273330](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45593273330) os dois jobs pararam antes de confirmar JUnit. Em [45604787953, `36f6cc6`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45604787953), os dois passaram no JUnit, mas o coletor saiu com zero bytes e `WindowContentFrameStats` não deu timestamps. Esse histórico não é ausência de quadros desenhados.

**Composição e apresentação verificadas no contraste controlado:** [45607960194, `56d5923`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45607960194) passou nos dois renderizadores API 35/x86_64, sem gravador, com as mesmas poses e quatro janelas ABBA por renderer. Só esse trecho foi repetido. O Perfetto leu a configuração via stdin, gravou no diretório permitido e fechou naturalmente. Em cada convidado, as quatro janelas ficaram cobertas. Por janela, houve 89 a 90 timestamps distintos de apresentação do `FrameTimeline` e 89 a 90 slices `composite` ligadas ao app pelo token. Os resultados são intervalos entre os p95 das duas janelas, em ms:

| Renderizador | `composite` no SurfaceFlinger, RGBA → WebP | Início do SurfaceFrame até apresentação, RGBA → WebP |
| --- | ---: | ---: |
| SwANGLE | 9,838 a 10,891 → 15,227 a 19,019 | 53,346 a 54,481 → 60,752 a 67,809 |
| SwiftShader | 11,677 a 11,898 → 11,104 a 11,804 | 30,351 a 40,964 → 45,443 a 46,272 |

`composite` é tempo de parede de uma chamada, não tempo exclusivo de GPU ou HWC. O início do SurfaceFrame até o fence inclui etapas sobrepostas; não subtrair percentis. O agendamento do worker `AnimatedImage*` mediu CPU de trabalho nativo, sem separar decode de snapshot. O intervalo p95 de apresentação ficou entre 302,754 e 307,031 ms nas oito janelas, que incluem holds intencionais de 300 ms. Isso não é medida de FPS sustentado. O WebP aumentou o custo de composição no SwANGLE; no SwiftShader, a composição ficou próxima apesar da latência maior. Não trocar decoder ou adotar cache de todas as poses por esse resultado. O próximo contraste útil é no `HabitatScreen` real com a mesma cadência, correlacionando `RenderThread`/upload HWUI e fences, sem refazer os microbenchmarks ou gravar outro vídeo. Só medir no POCO com autorização expressa.

O [`install -r` de `f09e881`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45470445008) segue válido para dados sintéticos e certificado compatível. Nenhum delta desta coleta toca persistência, migração, pacote, assinatura de atualização ou o mecanismo do ensaio. Sem repetição automática.

A revisão externa `entregas/tama-world-f1/rodada-cadencia-e-arte/` contém a pose neutra candidata de juvenil e adulto, uma proposta de ninho em quatro camadas e três WebP de sono adaptados das poses aprovadas. Os arquivos ficam fora de `app/src`: nenhuma fase passa a usar nova arte, e a eclosão, o descanso e o memorial não mudam. Falta aprovação visual, clipes próprios para as duas idades e ensaios das novas emendas depois da aprovação. As [decisões de tempo e migração](TAMA_WORLD_F1_DECISOES.md) permanecem inativas.

## Verificação desta revisão

`python3 scripts/android/audit-pip-f1.py` reproduz a auditoria offline dos hashes, alfa, emendas, atlas e idades. Foram preservados o runtime, os WebP aprovados, a prova de `36b744c`, a marcha e a saída do banho. Os controles novos são exclusivos da instrumentação descartável x86_64. Resultados derivados e procedimentos ficam em `entregas/tama-world-f1/`, fora do Git; não incluem APK ou dados do usuário.
