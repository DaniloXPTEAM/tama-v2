# Habitat do TAMA V2 Test

A revisão do personagem e a comparação com o recorte anterior estão em
[Pip: recorte, marcha e reações](TAMA_V2_PIP_ANIMACAO.md). Os registros abaixo descrevem
rodadas anteriores. O proprietário rejeitou a animação exibida no POCO. Ver [o registro e os
critérios para refazer a animação](TAMA_V2_POCO_INCIDENCIA_2026_11_25.md).

O Habitat é a tela do pet no pacote Android `ai.tama.assistant.tamav2test`. Abra **Habitat** pelo ícone de casa ao lado das cinco abas da barra inferior. Você também pode continuar usando os acessos anteriores. Ao voltar, o app mostra a mesma aba. O Android Normal continua com o percurso anterior.

No Habitat, o botão **Avatar** troca apenas a figura exibida neste cenário. Você pode manter o avatar do perfil, escolher o Pip original ou experimentar um dos quatro retratos prontos no app. Esses retratos são estáticos. A seleção fica salva no Test sem adotar, gerar ou sincronizar um avatar, nem substituir a foto, o emoji ou os clipes do perfil.

## Primeiro lote de poses do Pip

O Pip acordado alterna caminhadas, observação e pausas em repouso, sem repetir um clipe de sentar a
cada volta. As fases bípedes flexionam as patas e sentam; a quadrúpede se acomoda sobre quatro
apoios. Com energia para brincar, um sucesso registrado durante a exibição do Pip pode causar um
salto curto, pouso e recuperação. Falha, Stop, reabertura e toque não disparam esse salto. Sono e
cansaço não reproduzem a comemoração. Não mudou o avatar do perfil nem o Android Normal.

O ovo intacto, o aviso e a eclosão são uma **fixture isolada do emulador**, sem acesso no app.
Despertar continua sendo uma fase já nascida. Não há incubação, escolha de espécie ou mudança no
memorial e nas gerações reais. Veja [o primeiro lote e seu ensaio](TAMA_V2_PIP_LOTE_APROVADO.md).

## Da P1 ao cenário habitado

A P1 trouxe respiração, piscada e reações, mas mantinha o Pip praticamente fixo. As seis imagens mostram o Pip em uma pose de três quartos, com patas sobrepostas e uma sombra clara pintada. A malha muda pequenas regiões da figura; não fornece passos articulados ou vistas de outros ângulos. Na rodada anterior, as artes, a malha, as curvas da animação corporal e os clipes do perfil permanecem os mesmos. A mudança está no cenário: o ponto de contato, a escala por distância e a sombra acompanham a silhueta enquanto ela se desloca. Não é uma marcha nova.

| Etapa | O que mudou | Arquivos-chave |
|---|---|---|
| Chão e perspectiva | Faixas de chão para os cinco cenários e uma faixa neutra para fotos. A sombra segue o ponto de apoio calibrado por fase. | `HabitatVisuals.kt`, `HabitatChoreography.kt` |
| Deslocamento e pausa | Pip muda de posição e profundidade, visita pontos da pintura e para para observar. Jovens fazem trajetos curtos; o cansaço leva ao cantinho ou interrompe as voltas. Humor, energia, vínculo e curiosidade mudam o ritmo e as escolhas. | `HabitatChoreography.kt`, `PipFigure.kt` |
| Interação e precedência | Toque aponta o olhar, toque repetido pode variar a resposta e segurar ou deslizar de lado dá um carinho visual. O toque no chão ou no ponto de interesse convida Pip, quando disposto. Trabalho, sucesso e erro interrompem o passeio; Stop volta ao repouso, sem uma comemoração. | `PipFigure.kt`, `HabitatVisuals.kt`, `HabitatScreen.kt` |
| Acesso e visuais | Atalho do Test usa `ROUTE_PET`, sem criar uma aba. Os visuais persistem nas preferências do ambiente, separados do perfil. | `MuseBottomBar.kt`, `NanoMuseHome.kt`, `HabitatLooks.kt`, `HabitatPreferences.kt` |

Pip cumprimenta na reentrada. Há uma única rotina de cena enquanto ele está visível em primeiro plano, inclusive na ampliação. Ela reutiliza a figura e a sombra, limita a frequência e para quando a cena sai de vista ou é coberta. Com a redução de movimento ligada, não há passeios e o toque ainda tem retorno visual estático. Caminhar, explorar ou tocar não concedem XP, não recuperam necessidades e não escrevem memória. Os cuidados explícitos continuam com as regras existentes.

**Ciclo real.** Despertar já é a primeira fase do Pip nascido. O Habitat não cria incubação nem muda o nascimento ou as seis fases.

### Verificação

**Código testado: `a7daa47`.** A [execução final no Android 15 `x86_64`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45388141705/job/138424389233) passou **120 testes JVM e 19 no emulador**: 1 controle, 1 demo, 3 de presença, 8 de persistência, 5 de Habitat e 1 de redução de movimento. O guest era descartável, com dados sintéticos e IPv4/IPv6 restritos a loopback. Não houve chamada a provedor. No host, 79 testes Kotlin conferiram os comportamentos locais, fases, necessidades, recompensas, vestuário e registros do pet.

| Gravação real do emulador | Duração | Observação |
|---|---:|---|
| `pip-habitat-60s.mp4` | 60,00 s | Pip Companheiro no ateliê, sem toques. É possível ver os deslocamentos, a mudança de escala e as pausas. A faixa de nome, nível e XP fica acima da cena, sem tapar o rosto. |
| `pip-habitat-interacoes.mp4` | 19,92 s | Dois toques, toque prolongado, convite pelo chão e passagem por trabalho, sucesso, erro, Stop e cansaço. Os eventos são da fixture local; não são uma chamada real a um modelo. |

[Baixar os dois MP4 em maior resolução](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45388141705/artifacts/14918417068), com retenção de sete dias. As cópias compactas e os recibos com SHA-256 ficam em `entregas/tama-pip-habitat/` no workspace. A taxa de 12 fps das cópias é do arquivo, não do app.

**Desempenho ainda pendente em aparelho.** Antes de gravar, foram medidos 3.224 ms de CPU do processo em 6.001 ms, PSS de 267.573 KiB e 61 de 62 quadros com jank (`gfxinfo`, p50 de 150 ms) no renderer `swangle`. O vídeo confirma que há movimento e reação, mas a renderização no emulador foi irregular e não comprova fluidez no POCO. A revisão visual cobriu o ateliê; os outros mapas de chão foram exercitados no host. O seletor real de fotos e um teste no telefone continuam fora desta validação.

<details>
<summary>Histórico da P1 e correções de verificação</summary>

- [P1 `45270850702`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45270850702), `9648a99`: vídeo curto real; controle, demo, persistência e movimento reduzido passaram, com falhas em presença e Habitat. A amostra de desempenho rodou com o gravador ativo e não é diretamente comparável.
- `9bf69f9` implementou deslocamento e atalhos. A [primeira execução desta revisão](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45380490974) gravou, mas o exportador rejeitou trilhas do gravador.
- `fd0d713` separou a invalidação da figura, da posição e da sombra e exportou só a trilha de vídeo. Na [segunda execução](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45383370868) os dois cortes foram publicados, mas os testes de tela ainda falharam em Aplicativos e Restaurar. Os avisos de cuidado aparecem por cima dessa área; as verificações passaram ao aguardar que saíssem antes de tocar, sem trocar regras de cuidado ou asserções.
- `30a4487` reduziu o tamanho dos trechos publicados pelo GitHub, que truncava a cópia compacta, e ajustou a espera nos testes. A [terceira execução](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45385690668) passou com a mesma fonte de app de `fd0d713`. Ao revisar o vídeo, viu-se que o painel de XP podia cobrir o rosto no extremo esquerdo. `a7daa47` moveu o painel para fora da cena e foi gravado novamente.

</details>

Nessa rodada anterior, as seis artes, `PipMotion.kt`, `PipRig.kt`, o player de avatar e as regras em `io.github.nanomuse.pet` ficaram intactos. Sem merge, novo APK publicado ou instalação em aparelho. Plano em [Habitat do Pip](planos/TAMA_V2_HABITAT_IMERSIVO.md).


## Cuidado e progresso

- A faixa acima da cena mostra nome, nível e XP sem cobrir o pet. O botão no canto amplia o cenário. **Usar avatar do perfil** mantém a foto, o emoji ou o vídeo já configurado.
- **Alimentar**, **Brincar** e **Descansar** chamam os mesmos cuidados de antes. A faixa abaixo dos botões mostra o humor e o prazo para alimentar e abre as necessidades detalhadas.
- **Higiene** dá um banho de espuma visual. Não muda necessidades, XP nem o prazo da alimentação.
- **Evoluir** abre a evolução, as fases e as missões. Não concede XP nem avança o nível por toque. A área de trabalho abre as atividades e os minijogos que já existiam. O menu mantém acesso ao histórico quando há gerações anteriores.
- No memorial, os controles de cuidado e personalização não são exibidos. As regras da geração, alimentação e luto continuam as existentes.

## Personalização

- **Ambiente:** ateliê, praia, cascata, laboratório e vale noturno. **Escolher imagem** abre o seletor do Android. Apenas a imagem escolhida é redimensionada e salva no armazenamento privado do app, sem envio a um provedor. **Restaurar padrão** volta ao ateliê sem apagar a imagem importada nem tocar nos outros ajustes.
- **Mobiliário:** troca a cor do tapete junto ao pet. **Equipamentos:** muda a luz da tela ilustrada. **Decoração:** adiciona luzes ou folhas e abre os visuais existentes do pet.
- Os cenários são ilustrações novas geradas para a tela, sem texto ou avatar embutido. As figuras transparentes das fases derivam da arte já presente no app. As preferências visuais ficam separadas do progresso e do relógio de vida do pet.

## Troca de painel durante a eclosão

Se o painel ampliado se conectar antes de o anterior sair, a eclosão já iniciada termina uma vez.
A troca não entrega XP extra, não reinicia o nascimento e não muda a foto do perfil. O teste JVM
reproduziu a ordem de eventos e verificou a correção. A fluidez e o retorno após reabrir o app ainda
precisam de conferência no aparelho. Nenhum arquivo de arte foi substituído nessa correção.

## Conferência no aparelho

1. Abra **Habitat** pela barra inferior e confira nome, fase, nível, XP e avatar. Use **Avatar** para testar um retrato e volte ao Pip. Confira a ampliação e a volta à mesma aba.
2. Troque os cinco cenários, importe uma imagem do seletor e reabra a tela. Restaure o cenário padrão e confira que tapete, luz, decoração e XP não foram reiniciados.
3. Toque em Higiene e em Evoluir. O primeiro só exibe o banho; o segundo abre o progresso. Teste os cuidados existentes e os minijogos em uma instalação de teste separada.
4. Confira o modo escuro, texto ampliado e o memorial sem controles de cuidado. Não limpe dados, altere o relógio nem use uma instalação de uso pessoal para simular o memorial.
