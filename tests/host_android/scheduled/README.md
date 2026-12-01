# P21: agenda do TAMA Test no host

A suíte compila `ScheduledTask`, `ScheduledTaskStore`, `ScheduledTaskManager` e
`ScheduledTaskAlarmReceiver` reais. Preferências em memória guardam o JSON e os recibos que o
código escreve. O alarme falso modela identidade por componente, ação, código e dados, sem incluir
extras. O teste chama o receiver diretamente e conta suas entregas a um executor falso. Não executa
AlarmManager real, FGS, agente, provedor ou Android.

## Rodar sem SDK ou rede

Use Java 21 e `kotlinc` 2.1.0 no `PATH`, com JUnit 4.13.2, Hamcrest 1.3, org.json 20231013
e `kotlinx-coroutines-core-jvm` locais. Os caminhos individuais `JUNIT_JAR`, `HAMCREST_JAR`
e `JSON_JAR` podem sobrescrever os nomes padrão. O script não baixa dependências.

```sh
export TAMA_JARS_DIR=/caminho/para/jars-locais
export COROUTINES_JAR=/caminho/para/kotlinx-coroutines-core-jvm.jar
bash tests/host_android/scheduled/run.sh test
bash tests/host_android/scheduled/run.sh normal
```

## Gravações concorrentes, primeiro delta sobre `0e78619`

- **Antes:** 8 falhas em 20 casos no Test. Uma conclusão regravou a rotina já excluída; outra
  desfez a desativação. Também foram reproduzidos perda de configuração ou histórico, perda de
  uma criação concorrente e rearme de um alarme já cancelado. O teste pausa uma thread depois
  de ler o JSON e deixa a outra concluir ou chegar ao bloqueio antes de soltá-la.
- **Depois:** os 20 passaram. A conclusão não recupera a rotina excluída nem muda a opção de
  ativação. Salvar uma edição preserva o histórico atual, incluindo a atribuição ao horário,
  e aplica a configuração nova. Criações e conclusões simultâneas preservam seus resultados;
  o limite de 50 registros permaneceu. Um novo manager lê o mesmo JSON, não reinicia o app.

## Identidade do alarme, segundo delta local

- **Antes:** mantida a correção de concorrência, as duas rotinas com UUIDs sintéticos distintos
  ficaram salvas, mas só a segunda manteve um alarme. Desativar a primeira apagou também o
  alarme da segunda. Os 8 novos casos falharam; os 20 anteriores passaram.
- **Depois:** **28/28 no Test**. A chave inclui o ID inteiro em `Intent.data`; `trigger_at_ms`
  continua só como payload. Editar, rearmar, desativar ou excluir uma não mexe no alarme atual
  da outra. Ao tocar numa chave legada, o Test a consulta sem criar um token, cancela-a e tenta
  rearmar as outras rotinas habilitadas do mesmo código que ainda não têm token novo. O rearme
  geral limpa chaves legadas de linhas conhecidas, inclusive desativadas, sem duplicar as novas.
- **Normal:** 14 passaram e 14 exclusivos do Test não se aplicaram. A identidade e a lógica
  legadas continuam inalteradas. Os 11 testes de horários/JSON e o controle de fallback para
  alarme inexato passaram nas duas variantes simuladas.

## Entrega repetida ou antiga, terceiro delta local

- **Antes:** o receiver encaminhou 2 vezes o mesmo disparo repetido. Uma entrega legada que ficou
  na fila acionou a configuração editada, e uma entrega antes do horário foi aceita. Foram 3 falhas
  em 32 casos, com os 28 anteriores e o controle de alarme legado de execução única passando.
- **Depois:** **37/37 no Test**, 9 casos do receiver/aceite e 28 anteriores. O Test guarda um recibo
  novo com ID e horário para cada alarme armado, sem alterar o JSON das rotinas. Antes de entregar
  ao executor, confere rotina habilitada, recibo e horário e consome o recibo com `commit()`. Replay,
  horário errado, sinais da configuração anterior e falha de gravação não chegam ao executor falso.
  Rearma estritamente depois do horário consumido. Um alarme intocado de antes da correção continua
  elegível uma vez; depois de desarmado ou substituído, o aviso antigo não vale mais.
- **Normal:** 18 controles passaram e 19 casos exclusivos do Test não se aplicaram. O receiver não
  usa os recibos no Normal. A chamada de handoff continua sem aguardar o agente terminar.

Também houve compilação isolada das classes de agenda e do receiver contra as assinaturas de um
JAR local de API 26, com executor substituído. Isso não é build Gradle, instalação ou teste em API 26.

## Limites e próximo ensaio

O bloqueio vale no mesmo processo e não cobre o agente depois do aceite. Pausar/excluir antes do
aceite recusa o disparo; não revoga um trabalho já aceito. O recibo consumido é gravado antes do
handoff; uma queda entre consumo, rearme e envio pode perder a ocorrência, não há retomada garantida
nem prova de resultado único no provedor. O teste usa mapa em memória, não mede persistência em disco,
latência de `commit()` ou prazo de `goAsync` no sistema. Não cobre múltiplos processos ou escrita
fora do manager. IDs das rotinas, JSON de exportação e permissões não mudaram. O pacote `.8` não mudou.

A troca da chave legada é no próximo rearme ou alteração, não forçada no update do pacote. Em guest
Android autorizado, verificar chaves reais, transição legada, disparo/recebedor/FGS, repetição, edição e
reabertura com dados sintéticos, sem importar dados do proprietário. P21 parcial; build e execução
Android `NOT_RUN`, `SECURITY_RELEASE=BLOCKED`. Esses deltas não estão no ZIP de `0e78619`.
