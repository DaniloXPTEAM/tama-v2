# Habitat do TAMA V2 Test

A tela do pet no pacote `ai.tama.assistant.tamav2test` usa o layout Habitat. Abra o pet no mesmo lugar de antes. O atalho de volta e a navegação do restante do app não mudaram. A edição Android normal continua abrindo a tela anterior.

## Presença do Pip (P1)

O Pip usa a mesma arte das seis fases. Ele respira, pisca em intervalos variados e olha na direção de um toque. Toque no personagem para um carinho visual: isso não conta como Brincar e não muda humor, vínculo, XP ou necessidades registrados. A ampliação mantém o ritmo do Pip e não repete um resultado de tarefa. Foto, emoji e vídeo escolhidos não recebem um novo rosto.

| Contexto | Resposta do Pip |
|---|---|
| Repouso | Respiração leve, pequenos olhares e movimento discreto de asas e cauda. Com bom humor, o repouso fica mais aberto, sem confundir isso com uma tarefa concluída. |
| Toque ou retorno | Olha para o ponto tocado e se inclina brevemente. Ao voltar para a tela, ergue a cabeça. Não registra lembranças novas. |
| Cansaço | Olhos pesados, um bocejo na transição e, com energia muito baixa, postura de sono e respiração lenta. |
| Tarefa em curso | Atenção voltada ao trabalho, sem alterar a execução do agente. |
| Resultado registrado | Sucesso tem uma comemoração curta. Erro dá um recuo suave. Cancelamento ou resultado desconhecido volta ao repouso sem comemorar. |

A presença lê as necessidades e os resultados já existentes. Não muda a regra de morte, decadência, renascimento, cuidados ou recompensas; a pose é recalculada quando a tela volta. Não chama modelos nem gera vídeos. A deformação usa um buffer reaproveitado por figura, e a janela recebe uma imagem comum, sem malha acelerada. A animação local fica limitada a 30 atualizações por segundo, para ao sair de vista ou pausar a tela e respeita a opção de desligar animações do Android. Não foram adicionados controles, atividades ou recompensas da P2 em diante.

### Estado da verificação P1

A [execução isolada `45270850702`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45270850702) no Android 15 `x86_64` (`9648a99`) gravou a demo real com a rede do guest restrita a loopback. Controle, demo, 8 testes de persistência e movimento reduzido passaram. As suítes de presença (retorno da satisfação ao sono) e Habitat (atividade e restauração de cenário) ainda têm falhas. Na gravação, CPU do processo de 774 ms em 3.220 ms de repouso, PSS de 265.445 KiB e 143 de 148 quadros com jank em `gfxinfo`. A renderização por software e a gravação concorrente não isolam o desempenho do Pip no aparelho. A P1 não foi aprovada; a P2 não começou.

## Cuidado e progresso

- O cartão principal mostra o nome, o nível, o XP real e o avatar do pet. O botão no canto amplia o cenário. Uma foto, emoji ou vídeo já configurado como avatar continua sendo usado.
- **Alimentar**, **Brincar** e **Descansar** chamam os mesmos cuidados de antes. A faixa abaixo dos botões mostra o humor e o prazo para alimentar e abre as necessidades detalhadas.
- **Higiene** dá um banho de espuma visual. Não muda necessidades, XP nem o prazo da alimentação.
- **Evoluir** abre a evolução, as fases e as missões. Não concede XP nem avança o nível por toque. A área de trabalho abre as atividades e os minijogos que já existiam. O menu mantém acesso ao histórico quando há gerações anteriores.
- No memorial, os controles de cuidado e personalização não são exibidos. As regras da geração, alimentação e luto continuam as existentes.

## Personalização

- **Ambiente:** ateliê, praia, cascata, laboratório e vale noturno. **Escolher imagem** abre o seletor do Android. Apenas a imagem escolhida é redimensionada e salva no armazenamento privado do app, sem envio a um provedor. **Restaurar padrão** volta ao ateliê sem apagar a imagem importada nem tocar nos outros ajustes.
- **Mobiliário:** troca a cor do tapete junto ao pet. **Equipamentos:** muda a luz da tela ilustrada. **Decoração:** adiciona luzes ou folhas e abre os visuais existentes do pet.
- Os cenários são ilustrações novas geradas para a tela, sem texto ou avatar embutido. As figuras transparentes das fases derivam da arte já presente no app. As preferências visuais ficam separadas do progresso e do relógio de vida do pet.

## Conferência no aparelho

1. Abra o Habitat e confira nome, fase, nível, XP e avatar em relação ao pet já existente. Teste a ampliação e o retorno.
2. Troque os cinco cenários, importe uma imagem do seletor e reabra a tela. Restaure o cenário padrão e confira que tapete, luz, decoração e XP não foram reiniciados.
3. Toque em Higiene e em Evoluir. O primeiro só exibe o banho; o segundo abre o progresso. Teste os cuidados existentes e os minijogos em uma instalação de teste separada.
4. Confira o modo escuro, texto ampliado e o memorial sem controles de cuidado. Não limpe dados, altere o relógio nem use uma instalação de uso pessoal para simular o memorial.
