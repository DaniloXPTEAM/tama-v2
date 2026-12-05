# Solicitação one-shot de APK Android privado

`request_id: coder-handoff-2026-11-18-02`

## Reexecução após correção de compilação

O pedido `coder-handoff-2026-11-18-01` acionou o run `47516733610`, que falhou na etapa
`Assemble parallel test locally`, com erro Kotlin em `ChatScreen.kt:6439`. Nenhum APK válido foi
produzido ou enviado; as etapas de entrega e QA ficaram sem execução, e nenhum aparelho foi alterado.
A correção move a
leitura do estado de nomeação para o escopo de composição da tela e adiciona uma regressão estática.
Este pedido `-02` autoriza uma única nova tentativa inicial; não repetir nem fazer rerun automático.

## Fonte fixada

- Branch: `arena/cfeb18b9-tama-v2`
- HEAD remoto-base selecionado: `45c3a4f13b7d778ab9ad41280cf64639cffc3f52`
- Árvore-base: `d4d95d4ec20fcfd3b1761c66be04949fffb91d2e`
- O SHA usado pelo build é o commit completo que adiciona/altera este pedido e o workflow revisado; o run precisa confirmar `GITHUB_SHA` igual ao checkout. Não atribuir o APK ao SHA-base se o run usar outro commit.

## Escopo do run

O commit com este arquivo, o gate revisado em `.github/workflows/android.yml` e a mensagem
`[tama-private-apk-delivery]` solicita uma única tentativa inicial no Actions (`run_attempt == 1`).
O workflow monta `:app:assembleTamaTest` e o APK debug normal apenas para conferir a separação de
identidades. Antes de QA, verifica que o Test APK é arm64-v8a, debuggable, `ai.tama.assistant.tamav2test`,
`versionCode 530`, `versionName 1.0.9-tama.1-teste.7`, minSdk 26 e targetSdk 35; registra certificado
SHA-256 e hash do APK. Só o Test APK pode ser enviado, depois da validação de assinatura estável,
a uma pasta nova do Drive com permissão owner-only verificada.

O workflow não configura `upload-artifact`, GitHub Release ou link público. Os testes de host e
Android disponíveis são executados após a geração e a entrega privada inicial. Nenhum teste instala
o APK no POCO, limpa dados ou altera o aparelho. Um run verde, sozinho, não equivale a QA física ou
homologação.

## Integridade do gatilho

O primeiro step compara o commit executado com seu pai, verifica que este arquivo mudou, confere os
pins dos submódulos `ish` e `proot` e exige a primeira tentativa; isso ocorre antes da configuração
da toolchain e do uso de secrets. Se qualquer condição falhar, o job para sem montar ou enviar APK.

Não adicionar keystore, segredo, token, ID de pasta ou credencial a este arquivo, ao repositório ou
à saída pública do Actions. Se a assinatura ou a privacidade do Drive não puderem ser comprovadas,
a entrega falha fechada e o APK permanece `NOT_DELIVERED`.
