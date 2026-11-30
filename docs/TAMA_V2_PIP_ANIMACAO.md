# Pip: recorte, marcha e reações no TAMA V2 Test

O ensaio `a7daa47` mostrava Pip andando pela tela, mas os pés viajavam junto com a imagem. A
faixa de XP já estava fora do rosto. Esta revisão trata o personagem, não o cenário. O alvo é
`ai.tama.assistant.tamav2test`; quarto, enquadramento, pinturas aprovadas, outros avatares, perfil,
Android Normal, Agnes e regras de cuidado/progresso ficam como estavam.

O [primeiro lote de repouso e salto](TAMA_V2_PIP_LOTE_APROVADO.md) usa este rig. A evidência desta
página é da revisão de marcha anterior, não da integração do lote.

## O que foi recuperado antes de editar

| Fonte consultada | O que de fato sustenta | Decisão |
| --- | --- | --- |
| Git, caminho da arte no Test e histórico do Habitat | Seis recortes ainda em ¾. As poses originais de evolução e `nm_avatar_idle.webp` alinham ao recorte com erro RGB interior médio de 1,36 a 1,57 em 255, após redimensionar/cortar. Os quatro `nm_motion_*.mp4` mostram o dragão com reações/props do perfil e fundo opaco, não um ciclo de caminhada. Não foi localizado modelo, rig nem atlas de caminhada de Pip. | Reutilizar os pixels das pinturas, sem substituir o dragão nem os vídeos do perfil. |
| Histórico T1/B3 no repositório e documentação do Drive (`05_TAMAGOTCHI_EVOLUIDO_INTEGRACAO.md`, `PetActivity.java`, `F9_MIDIA_MANIFESTO.txt`, pacote `animacoes_SL-001.zip`) | O manifesto lista sete MP4 e sete posters `slime_*` (idle, despertar, trabalho, criação, conquistas, evolução e chamada). Não lista marcha. A auditoria B3 descreve `PetLifeArtworkView` na tela de ciclo de vida; o `PetActivity.java` de **outra revisão** também tem `avatarRenderer`/`AvatarPlaybackDirector`, condicionado à espécie Slime. Não são provas da implementação do Pip. | Não importar ativos do Slime. A comparação histórica ajuda a separar repouso e eventos, mas não prova anatomia, transparência ou técnica do original. |
| Busca dirigida em Drive e anexos da conversa | Resultados relevantes limitaram-se a documentos/fontes do Pet legado e pacotes como R2.18. Foi possível ler fontes e manifestos, não abrir os ZIPs binários neste checkout. O checkpoint R2.18 relata mudança de instrumentação, não um ativo novo. Não apareceu mídia de marcha de Pip nos anexos visíveis. | O resultado é “não localizado nas fontes acessíveis”, não “nunca existiu”. Se aparecer o rig ou sprite autorizado do mesmo Pip, conferir identidade, alfa e licença antes de preferi-lo. |

Nenhum código ou mídia foi extraído do aplicativo comercial original. Nenhum APK legado foi
instalado ou executado. O mapa histórico do player de avatar trata loops de estado e celebrações
pontuais, não a locomoção de um pet interativo.

## Referências externas, sem inferir a implementação privada

- [Pokémon GO, Dev Insights: Buddy Adventure](https://pokemongolive.com/en/post/buddyadventure-devinsights/):
  a equipe descreve andar, comer e expressões específicos por espécie; Spheal rola em vez de receber
  o passo de outra anatomia. Aplicação: separar bípedes da fase quadrúpede e sincronizar gesto e reação.
- [Jurassic World Alive, Santuários](https://ludia.helpshift.com/hc/en/21-jurassic-world-alive/faq/1957-how-do-i-care-feed-play-interact-for-my-dinosaurs-in-sanctuaries/):
  cuidado/comida/brincadeira têm ações distintas na vista da criatura, também apresentadas no
  [trailer oficial dos Santuários](https://www.youtube.com/watch?v=N9zi10NQLqs). Em
  [Jurassic World: The Game](https://ludia.helpshift.com/hc/en/15-jurassic-world-the-game/faq/389-dinosaur-feeding-and-levels/),
  alimentação faz parte da progressão. Aplicação: toque e carinho legíveis sem importar recompensas.
- [My Tamagotchi Forever](https://play.google.com/store/apps/details?id=eu.bandainamcoent.mytamagotchiforever&hl=en)
  e [Palworld](https://store.steampowered.com/app/1623730/Palworld/): cuidado, alimentação e
  crescimento têm respostas próprias. Aplicação: repouso e atenção comunicados pelo corpo, não só por um ícone.
- [Footskate Cleanup, Kovar, Gleicher e Schreiner](https://research.cs.wisc.edu/graphics/Gallery/kovar.vol/Cleanup/):
  referência técnica para fixar o pé no chão e suavizar a saída do contato. Não descreve o código dos jogos.

## Solução no Test

1. `scripts/android/build-pip-art.py` deriva seis atlas WebP sem perdas. A guia anterior fornece a
   região aproximada da silhueta, não o alfa final. A máscara usa a pintura alinhada, amostra cores
   internas para descontaminar a franja clara e retira a sombra de estúdio. Pontos de corte, contatos
   e hashes ficam em `scripts/android/pip-art.json` e `android/src/android/app/src/tamaTest/assets/pip/rig.json`.
   Para regenerar, use `python3 scripts/android/build-pip-art.py` na raiz (Pillow 11.3, NumPy 2.2
   e OpenCV 4.12 no ensaio).
2. `PipWalk` guarda a sola apoiada no espaço projetado do Habitat, inclusive quando o tamanho muda
   com a profundidade. Uma pata ou par diagonal sai de apoio, flexiona e pousa à frente; o outro
   permanece no lugar. Há um passo de antecipação antes do corpo sair e passinhos de ajuste ao
   chegar ou ser interrompido. O caminho, os destinos e os limites de piso da sala não foram refeitos.
3. `PipRig` usa texturas separadas para as patas com sobreposição oculta no quadril. O joelho dobra
   menos que o deslocamento da sola; os dedos rolam no ar e ficam planos em contato. Um complemento
   da textura sob a coxa fecha a junção com a cauda quando a pata revela essa área. Peito respira
   sobre o apoio; olhar, cabeça, asa e cauda têm pesos locais. A sombra geral é suave e cada sola tem
   um contato que perde intensidade ao levantar. É uma articulação 2D em perspectiva fixa, não um modelo
   3D que sabe virar de costas. Extensões e oclusões continuam limitadas à arte vista em ¾.
4. Toque é rápido, com cabeça e olhar atentos na direção do dedo; carinho (pressão longa ou gesto
   lateral) abaixa a cabeça, fecha os olhos e relaxa o peito, com balanço de cauda mais longo. O gesto
   não alimenta, altera vínculo, ganha XP nem muda o perfil. Trabalho e resultado mantêm prioridade.
   Movimento reduzido continua sem relógio; sair de foco pausa a figura.
5. O renderizador reutiliza malhas pequenas e bitmaps imutáveis; deixa de redesenhar a ilustração em
   um bitmap de software a cada pose antes do `Canvas`. O limite é de 1.105 vértices e 37.480 bytes
   de arrays de malha (fase quadrúpede), contra 2.451 e 88.236 no recorte anterior. Não inclui memória
   de texturas nem mede a fluidez percebida.

## Evidência visual e limites

### Close em bancada

Em `entregas/tama-pip-animacao/` no workspace da sessão:

| Arquivo | O que observar |
| --- | --- |
| `pip-comparacao.png` | Antes/depois do recorte na mesma escala. A placa clara de estúdio desaparece; aparecem o espaço entre as patas e a borda inferior da cauda. A sequência mostra qual sola sustenta o corpo. |
| `pip-bancada-companheiro.mp4` | 7,722 s a 800×532 e passo de 33 ms. O indicador verde permanece na mesma marca do chão enquanto tronco e pata oposta avançam. Toque por volta de 5,1 s; carinho por volta de 6,3 s. |
| `pip-bancada-evoluido.mp4` | 5,115 s a 800×532: um par diagonal apoia enquanto o outro passa. A vista ¾ limita a leitura da pata traseira mais distante; ela tem textura e contato próprios. |

As pranchas e os clipes em fundo quadriculado não são captura Android. Reprojetam os triângulos e
as texturas do código Kotlin da revisão `81145fb` em um rasterizador de bancada, com iluminação de
inspeção. Foram conferidas as seis fases em poses geradas por esse relógio: passagem das patas,
contato, reação e junção da cauda. A análise em 246 quadros por fase não encontrou triângulos
invertidos nesses 1.476 quadros. O recibo local `verificacao-bancada.json` registra tamanho e
SHA-256 dos arquivos. Isso não é garantia para toda pose ou foto possível.

### No Habitat real

Baseline reprovado: `entregas/tama-pip-habitat/pip-habitat-{60s,interacoes}.mp4`, no workspace da
sessão, fonte `a7daa47`. O vídeo anterior mostra o deslocamento no cenário, não patas articuladas.

**Fonte testada:** `81145fbc26a97c524caec4201f989f81491e570f`. A [execução no Android 15 x86_64](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45402884334/job/138475793900)
passou **123 testes JVM e 19 instrumentados** (1 controle de tela, 1 gravação, 3 de presença,
8 de persistência, 5 de Habitat, 1 de movimento reduzido). A fixture usa o tracker local,
com IPv4 e IPv6 limitados a loopback, sem chamada a provedor. Os testes verificaram, entre outros,
a pausa ao sair de foco, a prioridade de trabalho e resultados, Stop sem comemoração, o toque
estático em movimento reduzido, a escolha persistente de retrato e a ausência de alteração no perfil.
Não foi revalidado visualmente cada tipo de avatar importado ou cada sala.

| Captura ou edição das capturas | Duração | O que mostra |
| --- | --- | --- |
| `pip-android-antes-depois.mp4` | 6,00 s | As duas capturas no ateliê, lado a lado, sem acelerar nem parear o passo. A base branca que viajava com o recorte não aparece na revisão. |
| `pip-habitat-60s.mp4` | 60,00 s | Pip Companheiro sem toques. Na primeira travessia, de aproximadamente 3,5 a 5,8 s, as patas se afastam, passam e se juntam ao assentar. A faixa XP permanece acima do quarto. |
| `pip-habitat-interacoes.mp4` | 20,08 s | Roteiro com toques, pressão longa, convite pelo chão, trabalho, sucesso, erro, Stop e cansaço. As marcas em `cues.txt` registram as ações do roteiro, não comprovam que o gesto foi reconhecido. A diferença entre toque e carinho é legível na bancada, mas não ficou confirmada no corte final do Android. |

As cópias compactas recuperadas e verificadas por SHA-256 ficam em `entregas/tama-pip-animacao/`.
Os dois cortes Android têm 320×240 e 12 fps na cópia compacta; a taxa do arquivo não é a do app.
[Versões de maior resolução no GitHub](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45402884334/artifacts/14925805564),
com retenção de sete dias. O ZIP de maior resolução consta no run; a análise local usou as cópias compactas.

**Fluidez pendente.** Antes do gravador, o processo consumiu 2.636 ms de CPU em 6.045 ms,
com PSS de 266.356 KiB. O `gfxinfo` ainda registrou 62 de 65 quadros com jank (95,38%, p50 de
150 ms). Uma amostra em `swangle` não mede o desempenho no POCO. A revisão mostra apoio e
passagem de patas na vista ¾, não garante uma virada de corpo inteira nem uma marcha fluida.
Não houve teste físico, publicação de APK ou merge.
