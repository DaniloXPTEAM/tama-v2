# P21: agenda, alarmes e recuperação na MainActivity

**Estado: Android `NOT_RUN`.** Este recorte continua de `0bba8bc`. O kit
`TAMA_V2_P21_QA_ANDROID_0bba8bcac249.zip` permanece a referência da rodada e não foi alterado.
SHA-256: `080480105d8d991079f9eeca4efffade62547a57505dcd4e33e69323892688dd`.
O complemento contém os seletores de teste corrigidos e a sonda adicional. Não muda o código
principal Android, não inclui rascunhos P17/P22 e não reaproveita recibos de outro par de APKs.

## Investigação das duas falhas

Os nomes abaixo vêm de `tests/test_android_permission_lifecycle.py`. Eram falhas de **checagem
estática do chat**, não de pedidos de permissão ao Android.

| Teste | Causa e verificação |
|---|---|
| `test_retry_and_resume_auxiliary_writes_are_owned_by_parallel_setup` | Esperava chamadas com só o ID da sessão; o Test exige os IDs das linhas assistente do próprio turno. Retry/Resume capturam esses IDs antes do lançamento reservado, fazem as escritas sob seu job e checam cancelamento entre a limpeza, a gravação e a publicação do lembrete. Sem IDs, o Test não substitui a linha pela última resposta da sessão. |
| `test_cancelled_setup_only_restores_its_own_composer` | O delimitador procurava uma função não suspensa. O recorte atravessava outros métodos e checava outro `catch`. A restauração de imagem também havia sido consolidada no `finally`, junto com o caso de job que nunca começou. A checagem agora encontra a fronteira certa e exige dono do job, ausência de linha enviada e preservação de rascunho, anexos e edição mais novos. Um alarme usa o caminho headless e não tem direito ao compositor local. |

Resultado: de 24/26 no kit original a **26/26** na suíte estática corrigida, sem mudança do
runtime. Quatro contraprovas em cópias descartáveis retiraram, separadamente, os IDs de Retry,
os de Resume e os guardas de proprietário do texto e da imagem. Cada retirada falhou no seu
teste. Isso não concede nem exercita `SCHEDULE_EXACT_ALARM`, `POST_NOTIFICATIONS`, a permissão
assinada do receiver de boot ou as regras de FGS do Android. Nenhuma dessas permissões fica
aprovada por essa investigação.

Na inspeção do código, o receiver da agenda não é exportado. O manager tenta
`setExactAndAllowWhileIdle` e, se o Android recusar alarme exato, tenta o modo inexato.
O runner grava o histórico antes de publicar a notificação e trata `SecurityException` ao
publicá-la. Já o FGS é solicitado no handoff do alarme, antes de enviar ao modelo. Só o
Android pode confirmar entrega, janela de execução e ausência de aviso com a permissão
negada. O fallback inexato e a revogação de alarme exato com um alarme já armado não estão
homologados por estes casos.

## Rótulo da seção de rotina no diagnóstico de prompt

O relatório de tamanho do prompt identifica a contribuição de uma rotina agendada como
**Rotina agendada** em português do Brasil, em vez do identificador `ROUTINE`. As 17
localidades têm um rótulo para cada seção, na mesma ordem do enum `PromptSize.Section`.
É uma correção de apresentação: não altera o prompt enviado, a agenda nem o consumo.
O teste de recursos no host não substitui uma verificação da tela em Android.

## Execução e evidência exigida

Use uma **VM Linux x86_64 descartável autorizada**, com SDK/ADB, KVM, imagem oficial API 35
compatível com arm64, JDK 21 e os recursos indicados em `DEPENDENCIAS.txt` do kit. O kit
original continua executável, mas não contém esta prova da MainActivity. Use o kit complementar
para o aceite novo; não misture sua sonda nem seu APK com os do ZIP original. Deixe o ZIP
original intacto ao lado do ZIP complementar e extraia o complementar em uma pasta nova no
mesmo diretório. Confira os SHA-256 publicados e siga `README_EXECUTOR.md` do complemento.
De lá, com destino novo, a entrada continua:

```bash
bash ./executar-qa.sh "$HOME/tama-p21-qa-0bba8bc"
```

Se esse destino já existir, escolha outro nome. Montar uma vez em checkout limpo e executar
`clean35`, depois o `focus35` completo em outro guest, com o **mesmo par selado**. Não executar
um `focus35 provider-...` no lugar da suíte. Os quatro casos `p21-once`, `p21-reopen`,
`p21-daily`, `p21-stop` e os três casos abaixo têm todos de passar. O grupo roda antes da ponte
PyPI, com cerca IPv4/IPv6 de loopback e sem `adb forward` ou `adb reverse`.

| Caso de MainActivity | O que a sonda precisa observar no guest |
|---|---|
| `p21-ui-write` | Metas → Todas as rotinas → editor real. Salvar dois lembretes ONCE para o mesmo minuto e excluir um na agenda antes do prazo. Fechar a Activity. O alarme restante deve disparar pelo relógio/`AlarmManager`, produzir exatamente um POST sintético e salvar o turno no chat novo da rotina, preservando o outro chat. A rotina excluída não deixa token nem entrega observada no minuto ensaiado. O aviso real precisa conter a resposta e apontar para o chat correto. Ao reabrir, tocar no registro de execução deve mostrar a pergunta e a resposta na MainActivity. |
| `p21-ui-reopen` | Após `am force-stop` com PID vazio, outro PID lê a agenda, o mesmo registro ONCE concluído/desativado e o mesmo chat/linhas. O item excluído segue ausente. Depois da reabertura, a cópia do recibo de alarme consumido é um **controle negativo**: nenhum registro, linha ou sessão nova e zero POST. A prova positiva continua sendo o disparo real. |
| `p21-ui-denied` | O runner revoga `POST_NOTIFICATIONS` no guest antes da instrumentação, sem tocar na permissão do alarme exato. A sonda verifica `PERMISSION_DENIED` e avisos desabilitados no Android. Um novo lembrete salvo pela UI deve disparar e aparecer no chat, com um só POST e sem publicar aviso. O runner restaura o grant para os outros focos. Não simula o clique em um diálogo de permissões. |

Os minutos são relativos ao relógio do guest e a espera é limitada. Nenhum broadcast artificial
substitui o primeiro disparo. Usa modelo e conversas de fixture local sem autenticação, não
serviços externos reais. O cenário não reivindica reboot/Doze, entrega depois de um force-stop
antes do horário, `turn_id` autenticado, nem o toque no aviso: o destino é validado pelo
`PendingIntent`, e a navegação ao chat ocorre pelo histórico.

## Recibos e entrega privada

- Exija `api35=PASS`, `receipt_gate=PASS`, `p21=4/4` e `p21_mainactivity=3/3` no `resultado.txt`.
  Cruze `recibos.md`, `candidato.txt` e os dois recibos P21 do mesmo diretório. Na fonte atual,
  o `focus35` também exige o [recibo separado de Stop `turn_id`](TAMA_V2_HANDOFF_ANDROID_QA.md#hub-turn-stop).
  API 26 é separada.
- O runner só copia as quatro capturas da UI com dados sintéticos (`agenda`, `chat`, `reopened`,
  `denied`) para `p21-ui/` do `private_result_dir` depois do portão. `agenda` mostra o estado
  após o disparo, `reopened` o histórico após a parada de processo, e `chat` e `denied` mostram
  a entrega nas duas condições de permissão de avisos. Revise as imagens antes de arquivar.
  Nada é enviado automaticamente. Preserve as etapas sanitizadas e o estado de cada caso,
  inclusive falhas ou `NOT_RUN`.
- Só depois do aceite, releia o SHA-256 do `candidate.apk` do `private_build_dir` e compare com
  `candidato.txt`. Esse é o APK de QA a guardar com os recibos em local privado autorizado,
  nunca uma atualização da `.8`. Não envie sonda, keystore, dumps/logcat, logs Gradle brutos,
  credenciais ou dados de aparelho. Confirme as permissões da pasta privada antes de arquivar.
- Se apenas a infraestrutura mudar, repita com o mesmo par selado no checkout da montagem
  conforme o [handoff](TAMA_V2_HANDOFF_ANDROID_QA.md). Se a fonte mudar, novo selo e recibos
  do cenário corrigido e das regressões afetadas; não some resultados de builds diferentes.

## Bloqueio desta sessão

O sandbox continua sem `/dev/kvm`, SDK, ADB e JDK no PATH, com cerca de 15 GiB livres e 3,85 GiB
RAM, abaixo dos mínimos do runner. Só foi inventariado; não se repetiu o preflight. O job real
anterior `46048304229` já tinha sido bloqueado por orçamento antes de iniciar e não foi
redespachado. Não houve montagem, guest, APK, `candidato.txt` ou capturas reais. Os sete casos
Android estão `NOT_RUN`. Não houve instalação no POCO, e não há APK ou recibos Android para
arquivar no Drive.
`INSTALLED_BUILD=UNKNOWN` e `SECURITY_RELEASE=BLOCKED`. As integrações restantes do plano mestre
não foram adiantadas nesta rodada.
