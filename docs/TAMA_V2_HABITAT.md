# Habitat do TAMA V2 Test

O Habitat é a tela do pet no pacote Android `ai.tama.assistant.tamav2test`. Abra **Habitat** pelo ícone de casa ao lado das cinco abas da barra inferior. Você também pode continuar usando os acessos anteriores. Ao voltar, o app mostra a mesma aba. O Android Normal continua com o percurso anterior.

No Habitat, o botão **Avatar** troca apenas a figura exibida neste cenário. Você pode manter o avatar do perfil, escolher o Pip original ou experimentar um dos quatro retratos prontos no app. Esses retratos são estáticos. A seleção fica salva no Test sem adotar, gerar ou sincronizar um avatar, nem substituir a foto, o emoji ou os clipes do perfil.

## Da P1 ao cenário habitado

A P1 trouxe respiração, piscada e reações, mas mantinha o Pip praticamente fixo. As seis imagens mostram o Pip em uma pose de três quartos, com patas sobrepostas e uma sombra clara pintada. A malha muda pequenas regiões da figura; não fornece passos articulados ou vistas de outros ângulos. Nesta revisão, as artes, a malha, as curvas da animação corporal e os clipes do perfil permanecem os mesmos. A mudança está no cenário: o ponto de contato, a escala por distância e a sombra acompanham a silhueta enquanto ela se desloca. Não é uma marcha nova.

| Etapa | O que mudou | Arquivos-chave |
|---|---|---|
| Chão e perspectiva | Faixas de chão para os cinco cenários e uma faixa neutra para fotos. A sombra segue o ponto de apoio calibrado por fase. | `HabitatVisuals.kt`, `HabitatChoreography.kt` |
| Deslocamento e pausa | Pip muda de posição e profundidade, visita pontos da pintura e para para observar. Jovens fazem trajetos curtos; o cansaço leva ao cantinho ou interrompe as voltas. Humor, energia, vínculo e curiosidade mudam o ritmo e as escolhas. | `HabitatChoreography.kt`, `PipFigure.kt` |
| Interação e precedência | Toque aponta o olhar, toque repetido pode variar a resposta e segurar ou deslizar de lado dá um carinho visual. O toque no chão ou no ponto de interesse convida Pip, quando disposto. Trabalho, sucesso e erro interrompem o passeio; Stop volta ao repouso, sem uma comemoração. | `PipFigure.kt`, `HabitatVisuals.kt`, `HabitatScreen.kt` |
| Acesso e visuais | Atalho do Test usa `ROUTE_PET`, sem criar uma aba. Os visuais persistem nas preferências do ambiente, separados do perfil. | `MuseBottomBar.kt`, `NanoMuseHome.kt`, `HabitatLooks.kt`, `HabitatPreferences.kt` |

Pip cumprimenta na reentrada. Há uma única rotina de cena enquanto ele está visível em primeiro plano, inclusive na ampliação. Ela reutiliza a figura e a sombra, limita a frequência e para quando a cena sai de vista ou é coberta. Com a redução de movimento ligada, não há passeios e o toque ainda tem retorno visual estático. Caminhar, explorar ou tocar não concedem XP, não recuperam necessidades e não escrevem memória. Os cuidados explícitos continuam com as regras existentes.

**Ovo.** Despertar já é a primeira fase do Pip nascido. Não há estado nem arte oficial de ovo no app. Um ovo saltitante dependeria de aprovar uma apresentação à parte; esta revisão não cria incubação, não muda o nascimento e não altera nenhuma das seis fases.

### Verificação

- **P1 histórica, não aprovada:** a [execução `45270850702`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45270850702), no Android 15 `x86_64` (`9648a99`), produziu um vídeo curto na rede restrita a loopback. Controle, demo, persistência e movimento reduzido passaram; presença e Habitat tiveram falhas. A amostra anterior de CPU, PSS e quadros foi obtida com o gravador concorrente no `swangle`, não é um perfil de aparelho.
- **Revisão atual:** o ensaio de Android usa o Test e dados sintéticos no emulador descartável, com egresso IPv4/IPv6 bloqueado, exceto loopback. O roteiro prevê dois cortes em tempo real, 60 segundos sem interação e um trecho curto de toques, carinho, trabalho, sucesso, erro, Stop e cansaço. CPU, PSS e quadros são amostrados antes de iniciar o gravador. Compilar ou passar testes no host não comprova a aparência dos movimentos.
- **Status:** gravações novas e métricas do Android pendentes. Nenhum APK publicado ou instalado em aparelho. Plano e critérios em [Habitat do Pip](planos/TAMA_V2_HABITAT_IMERSIVO.md).

## Cuidado e progresso

- O cartão principal mostra o nome, o nível, o XP real e a figura escolhida. O botão no canto amplia o cenário. **Usar avatar do perfil** mantém a foto, o emoji ou o vídeo já configurado.
- **Alimentar**, **Brincar** e **Descansar** chamam os mesmos cuidados de antes. A faixa abaixo dos botões mostra o humor e o prazo para alimentar e abre as necessidades detalhadas.
- **Higiene** dá um banho de espuma visual. Não muda necessidades, XP nem o prazo da alimentação.
- **Evoluir** abre a evolução, as fases e as missões. Não concede XP nem avança o nível por toque. A área de trabalho abre as atividades e os minijogos que já existiam. O menu mantém acesso ao histórico quando há gerações anteriores.
- No memorial, os controles de cuidado e personalização não são exibidos. As regras da geração, alimentação e luto continuam as existentes.

## Personalização

- **Ambiente:** ateliê, praia, cascata, laboratório e vale noturno. **Escolher imagem** abre o seletor do Android. Apenas a imagem escolhida é redimensionada e salva no armazenamento privado do app, sem envio a um provedor. **Restaurar padrão** volta ao ateliê sem apagar a imagem importada nem tocar nos outros ajustes.
- **Mobiliário:** troca a cor do tapete junto ao pet. **Equipamentos:** muda a luz da tela ilustrada. **Decoração:** adiciona luzes ou folhas e abre os visuais existentes do pet.
- Os cenários são ilustrações novas geradas para a tela, sem texto ou avatar embutido. As figuras transparentes das fases derivam da arte já presente no app. As preferências visuais ficam separadas do progresso e do relógio de vida do pet.

## Conferência no aparelho

1. Abra **Habitat** pela barra inferior e confira nome, fase, nível, XP e avatar. Use **Avatar** para testar um retrato e volte ao Pip. Confira a ampliação e a volta à mesma aba.
2. Troque os cinco cenários, importe uma imagem do seletor e reabra a tela. Restaure o cenário padrão e confira que tapete, luz, decoração e XP não foram reiniciados.
3. Toque em Higiene e em Evoluir. O primeiro só exibe o banho; o segundo abre o progresso. Teste os cuidados existentes e os minijogos em uma instalação de teste separada.
4. Confira o modo escuro, texto ampliado e o memorial sem controles de cuidado. Não limpe dados, altere o relógio nem use uma instalação de uso pessoal para simular o memorial.
