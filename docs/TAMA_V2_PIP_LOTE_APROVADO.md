# TAMA V2 Test: primeiro lote aprovado do Pip

## O que entrou

| Arte de referência | Destino | Comportamento |
| --- | --- | --- |
| `01_ovo_movimento_idle` | Instrumentação Android somente | Nove quadros de 700 ms, ovo dourado intacto no ninho. O loop não avança o nascimento. |
| `02_ovo_eclosao` | Instrumentação Android somente | Nove quadros de 500 ms, em ordem e sem loop. O aviso é uma marca do roteiro. O botão de simulação confirma o consumo da eclosão antes do primeiro quadro. |
| `03_pip_idle_sentando` | Pip do Habitat Test | O rig conserva as pinturas por fase. O corpo se acomoda sobre as solas, respira, olha e pisca, e depois volta a se levantar. Intervalos e pausas variam. A fase quadrúpede se acomoda sem receber uma pose bípede. |
| `04_pip_saltinho` | Pip do Habitat Test | Antecipação, um arco, contato, amortecimento e olhar de recuperação. O salto cabe na janela de resultado existente, não usa o tempo de 4,5 s do GIF. Só uma conclusão de sucesso registrada, em primeiro plano, pode iniciá-lo; energia insuficiente, atenção concorrente ou saída de cena suprimem a animação. |

A experiência de ovo não é um menu, espécie, sistema de avisos ou regra do app. Na fixture, `Nilo`
é o nome da amostra fixa da arte, não um novo nome no jogo. Ao reabrir em outra Activity, as
preferências privadas da fixture levam diretamente ao último quadro, sem nova escolha. Até uma
interrupção durante a eclosão já consumida volta ao final. Não é um teste de vida da geração real.
O registro real de sucesso continua sendo responsabilidade do tracker e do `PetStore`; a figura
só o observa. Nenhuma necessidade, nome, progressão, memorial ou política de custo foi alterada.

O gesto de carinho continua local. Trabalho interrompe a coreografia, e falha ou Stop não iniciam
o salto. A rotina visível pausa fora do Habitat e não agenda movimentos quando a redução de
movimento está ativa. Nenhum clipe do perfil ou arte das seis fases foi substituído.

## Derivação da arte e execução

O ZIP de referência aprovado pelo proprietário tem SHA-256
`5a84a624e5e95857b03b34ac7f0a582c9535f5e52517182e44eb3344766a6013`. Os GIFs originais têm
fundo creme opaco e todos têm loop embutido. Eles não são texturas com transparência pronta.
O estudo rejeitou o primeiro matte por franja e piso residual. A segunda versão separa o fundo
por linha, recupera bordas com uma amostra de cor vizinha e isola a sombra na faixa inferior.
A sombra no cenário é desenhada separadamente. A ancoragem é o centro de contato do ninho,
não o centro de cada quadro. O alfa recortado pede inspeção no fundo escolhido; não foi validado
para qualquer fundo ou resolução.

Para reproduzir os dois atlas WebP sem perdas do ensaio, com o ZIP obtido do autor e Pillow 11.3,
NumPy 2.2 e OpenCV 4.12:

```sh
python3 scripts/android/build-pip-egg-fixture.py /caminho/TAMA_PIP_ANIMACOES_APROVADAS_2026-11-24.zip
```

O script verifica o hash do pacote, a igualdade dos PNGs com os quadros decodificados e o timing
do manifesto. Só grava os dois atlas e a descrição usados em `app/src/androidTest/assets/pip-approved/`.
Não versionar o ZIP, os GIFs ou quadros de origem. Os atlas de ovo e eclosão não integram o APK do
app, nem Test nem Normal. Os clipes `03` e `04` foram transpostos para o rig, sem incorporar novos
sprites ao app. A licença de código do repositório não é declaração de direitos sobre arte externa.

O workflow `tama-pip-emulator.yml` instrumenta exclusivamente o Test `x86_64` no emulador
descartável. Mantém IPv4 e IPv6 limitados a loopback, sem provedor. Os dois APKs temporários debug
não são artefatos do run. O ensaio de ovo e o Habitat têm gravações e amostras de CPU, PSS e `gfxinfo`
independentes, obtidas sem o gravador. Um contador exclusivo da captura do ovo mantém o
vídeo recebendo quadros depois de reabrir a cena estática. Ele não faz parte das métricas, não
avança a animação e não lê nem grava o estado da amostra. Prova em emulador não é aprovação de
fluidez no POCO.
