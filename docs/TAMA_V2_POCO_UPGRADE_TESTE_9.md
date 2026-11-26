# TAMA V2 Test `.9-poco`: validação sem entrega

A `.9-poco` (`1.0.9-tama.1-teste.9-poco`, código 532) mantém o pacote `ai.tama.assistant.tamav2test`, o assinador Test histórico e a ABI `arm64-v8a`. A opção é exclusiva do job privado de validação. O Test padrão, o Normal e o workflow da entrega `.8-poco` mantêm suas versões e finalidades. O job não publica, transfere ou retém o APK para download.

## O que o ensaio verifica

1. Antes de montar, exigir os três jobs verdes no [run `45834464197`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45834464197) de `2a50d00`, sem artefatos, e confirmar que as fontes do app, do smoke e dos nativos continuam as mesmas. A versão opt-in e a sonda de atualização são verificadas separadamente.
2. Conferir o hash, certificado, manifesto, ABI, permissões e os oito arquivos aprovados do Pip. Em um guest novo, instalar os bytes auditados da `.9` e conferir o hash do `base.apk` instalado. Testar abertura, RPC de desenvolvimento desligado, configuração local, chat, editor de duas referências, perfil, avatares e Habitat, com tráfego do guest restrito a loopback.
3. Em outro guest novo, instalar a `.8`, conferir o hash instalado e criar um chat com dois turnos e PNG sintéticos, o marcador de onboarding e XP do Habitat. Atualizar com `adb install -r`, sem uninstall, downgrade ou limpeza de dados. Exigir o mesmo UID, os bytes auditados da `.9`, as linhas carregadas pelo repositório de chat, o PNG idêntico e decodificável, onboarding concluído e XP preservado.

## Limite da base de atualização

A consulta somente leitura do Drive confirmou a `.8-poco` entregue: **79.274.259 bytes**, SHA-256 `fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca`. Essa consulta mede os metadados do Drive, não coloca o APK no runner. O ensaio recompila a fonte histórica `00039bc7385dc2c580502b30c064219802ab200c`. Só a autorização de montagem na cópia temporária do Gradle é adaptada ao job sem entrega, e os insumos nativos vêm da mesma fonte verificada. Se o hash da recompilação diferir, o ensaio prova a atualização apenas sobre **essa base recompilada**, não sobre o arquivo entregue. O resultado registra o hash usado e a comparação.

## Resultado no CI

O [job `140149616926`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45889877107/job/140149616926) concluiu com sucesso para `a91afa000a9441e46ed7f47c1c42c271d81a3595` (run `45889877107`, tentativa 1). O app e o smoke são equivalentes ao commit aprovado na matriz anterior, exceto pelos metadados opt-in e pela nova sonda de atualização.

| APK | Código | Tamanho em bytes | SHA-256 |
| --- | --- | --- | --- |
| `.8-poco` entregue, **apenas metadados do Drive** | 531 | 79.274.259 | `fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca` |
| `.8-poco` recompilada e instalada no guest | 531 | 79.274.351 | `3e06610f06727716b5f6a566b3c84c854861e8e670535be2e0974acdac2e17b8` |
| `.9-poco` auditada e instalada nos dois guests | 532 | 79.301.311 | `5c105c24a92b8c288daa7762bbbcd6ed18c11356da0e9fa3c9a8b9fb38d2f8f5` |

- **Pacotes:** ambos os APKs do runner passaram no certificado histórico (`e59cba96efa4eb219ed5a1903fd68f87aabb6cd27507cd6f88d104e25e0f934f`), identidade, `arm64-v8a`, permissões, CRC e 8/8 arquivos do Pip. A instrumentação ficou no APK separado. A leitura do `base.apk` confirmou os bytes instalados.
- **Instalação limpa da `.9`:** 11/11 etapas, incluindo `DEBUG_RPC_OFF` e aprovação de duas referências no diálogo. O verificador exigiu sete amostras de tela com contraste, um teste JUnit aprovado, nenhum marcador de crash/ANR do app e cerca de rede mantida.
- **Atualização 531 → 532:** aprovada sobre a **`.8` recompilada**. A sonda confirmou o chat, o PNG idêntico e decodificável, o estado de onboarding e o XP do Habitat. O job exigiu o mesmo UID e não desinstalou nem limpou dados. O hash da base retornou `matches_delivered=false`, portanto **não** é aceitação sobre a `.8` original do Drive.
- **Sem entrega:** zero artefatos de Actions e limpeza do runner confirmada. Nenhuma escrita no Drive. Os sete recibos da entrega `.8` continuam com os hashes registrados. O SHA-256 da `.9` acima identifica somente o APK descartado no ensaio, não um arquivo disponível para download ou uma futura recompilação.

**Verificação complementar:** 66 testes host do runner e do verificador passaram. Os controles com ADB simulado recusaram hash de base divergente e troca de UID, e preservaram o recibo histórico de 10 etapas da `.8`. O [CI Android geral em `c5b0ba8`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45890264242) também passou, sem artefatos. Esse commit atualizou apenas uma asserção estática que ainda esperava a condição Gradle anterior à `.8`; não mudou o app do ensaio.

Os dois guests eram Android 15 x86_64 com tradução `libndk_translation.so` e egress apenas em loopback. Não houve uso do POCO físico, conversas reais, conta externa ou Agnes real. Para completar a prova sobre a entrega `.8`, o APK original deve estar disponível por um canal privado no ambiente descartável; o ensaio da `.9` precisa seguir vinculado aos bytes que forem efetivamente verificados. A [PR #7](https://github.com/DaniloXPTEAM/tama-v2/pull/7) segue aberta, sem merge.
