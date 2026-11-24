# Pip: recorte, marcha e reações no TAMA V2 Test

O ensaio `a7daa47` mostrava Pip andando pela tela, mas os pés viajavam junto com a imagem. A
faixa de XP já estava fora do rosto. Esta revisão trata o personagem, não o cenário. O alvo é
`ai.tama.assistant.tamav2test`; quarto, enquadramento, pinturas aprovadas, outros avatares, perfil,
Android Normal, Agnes e regras de cuidado/progresso ficam como estavam.

## O que foi recuperado antes de editar

| Fonte consultada | O que de fato sustenta | Decisão |
| --- | --- | --- |
| Git, caminho da arte no Test e histórico do Habitat | Seis recortes ainda em ¾. As poses originais de evolução e `nm_avatar_idle.webp` alinham ao recorte com erro RGB interior médio de 1,36 a 1,57 em 255, após redimensionar/cortar. Os quatro `nm_motion_*.mp4` mostram o dragão com reações/props do perfil e fundo opaco, não um ciclo de caminhada. Não foi localizado modelo, rig nem atlas de caminhada de Pip. | Reutilizar os pixels das pinturas, sem substituir o dragão nem os vídeos do perfil. |
| Histórico T1/B3 no repositório e documentação do Drive (`05_TAMAGOTCHI_EVOLUIDO_INTEGRACAO.md`, `PetActivity.java`, `F9_MIDIA_MANIFESTO.txt`, pacote `animacoes_SL-001.zip`) | O manifesto lista sete MP4 e sete posters `slime_*` (idle, despertar, trabalho, criação, conquistas, evolução e chamada). Não lista marcha. A auditoria B3 descreve `PetLifeArtworkView` na tela de ciclo de vida; o `PetActivity.java` de **outra revisão** também tem `avatarRenderer`/`AvatarPlaybackDirector`, condicionado à espécie Slime. Não são provas da implementação do Pip. | Não importar ativos do Slime. A comparação histórica ajuda a separar repouso e eventos, mas não prova anatomia, transparência ou técnica do original. |
| Busca dirigida em Drive e anexos da conversa | Resultados relevantes limitaram-se a documentos/fontes do Pet legado e pacotes como R2.18. Foi possível ler fontes e manifestos, não abrir os ZIPs binários neste checkout. O checkpoint R2.18 relata mudança de instrumentação, não um ativo novo. Não apareceu mídia de marcha de Pip nos anexos visíveis. | O resultado é “não localizado nas fontes acessíveis”, não “nunca existiu”. Se aparecer o rig ou sprite autorizado do mesmo Pip, conferir identidade, alfa e licença antes de preferi-lo. |

Não foi extraído código nem mídia proprietária. Nenhum APK legado foi instalado ou executado. O
mapa histórico do player de avatar trata loops de estado e celebrações de uma vez, não um sistema
de locomover um pet interativo.

## Referências externas, sem inferir a implementação privada

- [Pokémon GO, Dev Insights: Buddy Adventure](https://pokemongolive.com/en/post/buddyadventure-devinsights/):
  a equipe descreve andar, comer e expressões específicos por espécie; Spheal rola em vez de receber
  o passo de outra anatomia. Aplicação: separar bípedes da fase quadrúpede e sincronizar gesto e reação.
- [Jurassic World Alive, Santuários](https://ludia.helpshift.com/hc/en/21-jurassic-world-alive/faq/1957-how-do-i-care-feed-play-interact-for-my-dinosaurs-in-sanctuaries/):
  cuidado/comida/brincadeira têm ações distintas na vista da criatura. Em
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
   e hashes ficam em `scripts/android/pip-art.json` e `src/tamaTest/assets/pip/rig.json`. Para regenerar,
   use `python3 scripts/android/build-pip-art.py` na raiz (Pillow 11.3, NumPy 2.2 e OpenCV 4.12 no ensaio).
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
   um bitmap de software a cada pose antes do `Canvas`. Dados do emulador não equivalem a benchmark
   no aparelho.

## Evidência visual e limites

Baseline reprovado: `entregas/tama-pip-habitat/pip-habitat-{60s,interacoes}.mp4`, no checkout da sessão.
A inspeção da revisão compara em close recorte escuro, repouso, apoio, passagem e pouso, toque e
carinho. O teste de projeção verifica a coordenada da sola, mas não substitui esse exame nem a
aprovação do usuário. Não houve teste físico, publicação de APK nem merge.
