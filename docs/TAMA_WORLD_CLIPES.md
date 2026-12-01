# F1: agendamento de clipes do Habitat

Escopo: TAMA V2 Android Test. O APK comum continua com a pintura/malha do Pip existente e não registra uma biblioteca nova de uso. A outra variante, a aparência do assistente e a política do jogo não mudam.

## Caminho reutilizado primeiro

| Origem no baseline `f09e881` | Destino e decisão |
| --- | --- |
| [`AgentAvatar.kt:53–59, 212–285`](https://github.com/DaniloXPTEAM/tama-v2/blob/f09e8816bc59d093ec2dff00ac95e7042354f20b/android/src/android/app/src/main/java/io/github/nanomuse/ui/avatar/AgentAvatar.kt#L53): `AgentMood`, escolha entre clipe pessoal, personalizado e `raw`, retrato embaixo, `key` por mídia | `PetAnimationController` e `PetAnimationPlayer`: clipe por estado/evento, playback identificado por token, uma vista e stand-in até a primeira pintura. Não importa `AgentMood`, atribuições nem `AvatarStore`. |
| [`LoopingClip`:319–370](https://github.com/DaniloXPTEAM/tama-v2/blob/f09e8816bc59d093ec2dff00ac95e7042354f20b/android/src/android/app/src/main/java/io/github/nanomuse/ui/avatar/AgentAvatar.kt#L319): `TextureView`, `MediaPlayer.prepareAsync`, volume zero, `MEDIA_INFO_VIDEO_RENDERING_START`, pausa/resume e descarte | Porte da implementação em `PipClipPlaybackInstrumentedTest.kt:PetAvatarVideoProbe`. Mantém o mecanismo, controla callback assíncrono antigo e libera o `Surface` e o player. Só no APK de instrumentação Test. Não confundir `TextureView.isOpaque=false` com alfa do codec. |
| [`AvatarMotion.kt`](https://github.com/DaniloXPTEAM/tama-v2/blob/f09e8816bc59d093ec2dff00ac95e7042354f20b/android/src/android/app/src/main/java/io/github/nanomuse/avatar/AvatarMotion.kt) e [`OwnClip.kt`](https://github.com/DaniloXPTEAM/tama-v2/blob/f09e8816bc59d093ec2dff00ac95e7042354f20b/android/src/android/app/src/main/java/io/github/nanomuse/avatar/OwnClip.kt): mapa local, codec/limite de duração e poster | Padrão aplicado aos identificadores de `PetClip` e a assets locais `pet/clips/`, com dimensões e duração limitadas. Não se portou importação de arquivo pessoal, sync, preferências, rede ou gerador de vídeo. |
| `HabitatScreen`, `HabitatVisuals`, `PipFigure`, `HabitatChoreography`, `PipPresence`, `PetStore` | Os atores compacto/expandido compartilham uma sessão por ID, espécie e fase biológica, não por nível de XP. `performCare().accepted` aciona `EAT`/`PLAY`/`SIT`; só `wash()==true` aciona `BATH`. Toque/carinho podem acionar `HOP`/`PET`, sem XP. `DOZING` pede `SLEEP`, se houver mídia. Não se reaproveita a presença do assistente para disparar clipe de festa. |

Código herdado sob GPL-3.0-or-later, com `NOTICE` e licenças preservados. SHA-256 de origem: `AgentAvatar.kt` `cd779bb2ab1673fe2c5eb70cd4e78a37422a82e0550df611f248b8b9ffe33d6f`, `AvatarMotion.kt` `881bb3f358209e8a3f6b560f4421729ceb7232da1e60f5329df86d7b1a2f7cc8`, `OwnClip.kt` `9318cca02222c555b3034b4b33d3ef6c0e16ff6b4a5e3c6a79bf3f4a1a78613a`. A arte dos MP4 e dos retratos do assistente não é reutilizada.

## Contrato da apresentação

- Um clipe cíclico só troca quando muda o estado ou chega um evento. Uma ação não reinicia por recomposição. Fila de uma posição: um cuidado pode ocupar o lugar de um gesto pendente, mas não corta uma ação em andamento. Variações de repouso disponíveis no catálogo podem tocar depois de pelo menos um ciclo completo. Sono não recebe toques de autonomia. Ao perder visibilidade, foco, habilitação de movimento ou a geração, descartar ações pendentes. No retorno, escolher só repouso/sono da situação atual. O caso de eclosão tem prioridade e não é repetido na sessão; a autorização persistida do nascimento continua com `PetStore.hatch`, não com a fila.
- Um GIF é preparado fora da UI, com `ImageDecoder` API 28+, `repeatCount` por tipo e `onAnimationEnd` para o evento único. O último drawable para de animar e permanece enquanto o novo carrega. O poster legado fica disponível se não houver clipe válido. Falha não fica sendo repetida em loop. Ao sair, parar e liberar callback e referência. Se a rota GIF não existe no sistema, usar a apresentação anterior. Não é prova de GIF animado no API 26/27.
- A sessão de clipes não roda o relógio da malha em paralelo e não desloca uma pintura parada. Locomoção continua uma lacuna: `WALK` exige arte que alterna apoios e integração espacial revisada. A incubação real ainda não foi habilitada. A fixture pode fornecer GIFs de repouso e eclosão ao mesmo player pelo catálogo de ovo e mantê-lo montado durante a transição; inicia a eclosão somente no retorno aceito de `PetStore.hatch`, encerra ao esconder a tela e não reconstrói o evento em `resume`. O atlas existente é o fallback do ensaio sem catálogo. Balanços e pulinho têm slots distintos, mas não há três artes aprovadas com ninho independente. Não há regras novas de incubação, fase, perfil, XP ou morte.

## Biblioteca e ensaio focalizado

1. `nm_motion_{idle,working,waiting,happy}.mp4`: apenas avatar, com ator e fundo no vídeo; inspecionados, preservados. O primeiro candidato reutilizado é **o código**, não esses recursos.
2. O lote privado `TAMA_PIP_ANIMACOES_APROVADAS_2026-11-24.zip` contém quatro GIFs e 36 quadros; a listagem de origem e a cópia local conferem. Os dois GIFs de cuidado já estão no mesmo Drive. Os seis originais são opacos e não foram enviados ao Git nem usados como overlay final. Não solicitar reenvio nem exigir rig. Ver matriz do dossiê para lacunas.
3. O [gerador](../scripts/android/build-pip-clip-probe.py) monta GIF e H.264 da mesma sequência do ovo **já versionada como fixture**, com o mesmo recorte e durações (9 × 700 ms). GIF tem alfa binário, H.264 `yuv420p` preenche o mesmo quadrado com um matte. A mesma ferramenta deriva `egg-hatch.gif` do atlas de eclosão já versionado (9 × 500 ms, não repete). A conversão não é reprodução byte a byte dos GIFs privados e não prova espuma/semialfa, criança/juvenil/adulto ou ninho em camada própria. `qa-receipt.gif` é um sinal geométrico descartável para verificar os cliques reais de comer/banho, não animação comercial. `probe.json` tem âncora, tamanho, cadência, codecs e SHA-256 de cada arquivo.
4. `[tama-world-f1] [tama-world-clips-only]` roda somente o delta Android da fila e da eclosão única, a regressão de seleção dos quatro retratos e o comparativo GIF/AVC sem e com REC no emulador cercado. A tela e o retângulo são iguais entre rotas; sem forçar invalidação de 33 ms na tela lisa. Confere pixels, transparência, pausa/descarte e captura amostra curta de `gfxinfo`, CPU e PSS. A CPU de codecs fora do processo não está no `Process.getElapsedCpuTime`. Não equiparar contagem de quadros de GIF com holds de 700 ms aos FPS disponíveis no telefone. Não usar fps do MP4 para inferir desempenho.
5. Decisão limitada: o caminho MP4 comum do avatar não é candidato a sobrepor recortes com alfa. Preservar sua técnica de transição e ciclo de vida. GIF é um candidato direto autorizado e não demanda rig. A rota final do Habitat continua condicionada a qualidade dos clipes reais, suporte API 26/27 e teste físico.

## F1: prévia visual de repouso, alimentação e banho

A comparação de recortes precede a ativação. O pack de revisão deriva `idle.webp`, `eat.webp`,
`bath.webp` e `neutral.webp` exclusivamente dos três GIFs recebidos do Pip. A remoção da chapa
creme separa sombra de estúdio, mantém tinta sólida (inclusive espuma) e estima o semialfa
possível das bolhas a partir de uma única composição opaca. Não é uma recuperação exata do alfa
original. As cores do interior não são chaveadas. A mesma escala uniforme por tomada e a mesma
âncora de chão registram os quadros num canvas 320 × 320. Entre os quadros de origem há amostras
compensadas de movimento, não novo modelo do personagem. Os cuidados começam e terminam na mesma
pose neutra do loop; tigela e banheira têm entrada e saída curtas incorporadas à mídia. O player
mantém o último quadro até preparar o próximo, sem fundo adicional. Sono e marcha não usam esses
três clipes como substituto.

O CI inclui `src/tamaHabitatCarePreview/assets/pet/pip-care/` apenas no build x86_64
`tamaTest` de instrumentação com `-PtamaHabitatCarePreview=true`. O opt-in local arm64
para montagem, sem instalação, está no [roteiro do POCO](TAMA_WORLD_F1_POCO.md). Nem Test
padrão nem Normal incluem o pack. A prévia escolhe apenas o Pip com arte **Despertar**,
sem fase biológica conhecida ou `HATCHLING`, sem atribuir fase a um pet legado. API 26/27
e as demais aparências mantêm a apresentação anterior. O [catálogo e as lacunas F1](TAMA_WORLD_F1_HOMOLOGACAO.md)
separam mídia aprovada, referências e estados faltantes.
No modo de revisão, um toque no chão solicita uma visita do Pip quando ele está em repouso.
O rig de duas patas deriva do pôster neutro do próprio pack. A posição dos apoios é calculada
no plano do quarto e reaproveitada pelo desenhista. Não se desliza um recorte parado nem se usa
um WebP de repouso como marcha. Depois que ele fecha os apoios, o player retoma no mesmo ponto.
O rig padrão continua separado. Os cuidados aguardam uma visita em curso, com uma fila visual
de uma ação aceita. O motor não espera a animação para confirmar o cuidado.

Os três WebP aprovados e o pôster continuam byte a byte. No banho o player nativo lê o prefixo
exato até a última pose na banheira (5.315 ms na mídia). Após o callback nativo, as cinco poses
existentes de saída são exibidas no mesmo retângulo, entre o hold da banheira e o neutro. A
espera de 150 ms por pose começa no commit de quadro da janela (API 29+, hardware) ou no draw
(API 28). Commit não equivale a apresentação na tela. O teste diferencia callback e timeout,
confere a âncora e registra índices. As fontes opacas ficam fora do Git e dos artefatos;
`manifest.json` continua descrevendo a arte aprovada. Para refazer apenas as peças derivadas:

```sh
python3 scripts/android/build-pip-care-motion.py /caminho/pip-care /tmp/pip-motion
```

Para reproduzir localmente (Pillow 11.3/libwebp, NumPy 2.2.6, OpenCV 4.12, três fontes privadas):

```sh
python3 scripts/android/build-pip-care-preview.py /privado/lote.zip /privado/comer.gif /privado/banho.gif /tmp/pip-care
```

`[tama-world-f1] [tama-world-clips-only] [tama-world-care-preview]` mantém os oito
ensaios de `4cc7377`, testa o rig original no modo sem pack e ensaia o percurso completo com o
pack, sem e com `screenrecord`. O vídeo esperado é uma tomada contínua: repouso, chegada à
esquerda, chegada à direita, alimentação, banho, repouso. O Android Test exige o ID e alvo de
cada solicitação, a chegada inclusive na saída de `TRAVEL`, os apoios alternados e a deriva dos
contatos, posições desenhadas e os recibos de cuidado. Traços de teste sobrevivem a falhas; só
um ensaio gravado aprovado pode produzir um vídeo marcado como verificado. O H.264 é só da
captura, não do overlay.

A fluidez é medida em ensaios próprios sem `screenrecord` e sem screenshots, duas repetições em
ordem invertida. Os controles comparam WebP e bitmap em canvas fora da janela, janela lisa,
quarto, quarto e bitmap RGBA, quarto e WebP nativo, e quarto/bitmap com atualização de texto e
layout. O mesmo protocolo roda com swangle e SwiftShader em guests distintos. Os resultados
registram custos de CPU, percentis de layout/draw, emissão/swap e GPU quando disponíveis, perdas
do listener e prazos excedidos. O controle de UI não é uma medição da tela Compose inteira; a
comparação nativa/bitmap acrescenta decodificação, uploads e troca de conteúdo juntos. Nenhum
conta FPS pela taxa de exportação MP4 nem atesta fluidez no POCO.

`[tama-world-care-capture-only]` repete a evidência visual sem reexecutar os oito ensaios ou os
controles de fluidez. Cite separadamente o SHA da execução completa. A prévia fica opt-in até
aprovação visual. Gemini Live continua `LIVE_NOT_IMPLEMENTED_IN_TAMA_V2`.
