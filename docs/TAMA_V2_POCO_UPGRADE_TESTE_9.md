# TAMA V2 Test `.9-poco`: validação sem entrega

A `.9-poco` (`1.0.9-tama.1-teste.9-poco`, código 532) mantém o pacote `ai.tama.assistant.tamav2test`, o assinador Test histórico e a ABI `arm64-v8a`. A opção é exclusiva do job privado de validação. O Test padrão, o Normal e o workflow da entrega `.8-poco` mantêm suas versões e finalidades. O job não publica, transfere ou retém o APK para download.

## O que o ensaio verifica

1. Antes de montar, exigir os três jobs verdes no [run `45834464197`](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45834464197) de `2a50d00`, sem artefatos, e confirmar que as fontes do app, do smoke e dos nativos continuam as mesmas. A versão opt-in e a sonda de atualização são verificadas separadamente.
2. Conferir o hash, certificado, manifesto, ABI, permissões e os oito arquivos aprovados do Pip. Em um guest novo, instalar os bytes auditados da `.9` e conferir o hash do `base.apk` instalado. Testar abertura, RPC de desenvolvimento desligado, configuração local, chat, editor de duas referências, perfil, avatares e Habitat, com tráfego do guest restrito a loopback.
3. Em outro guest novo, instalar a `.8`, conferir o hash instalado e criar um chat com dois turnos e PNG sintéticos, o marcador de onboarding e XP do Habitat. Atualizar com `adb install -r`, sem uninstall, downgrade ou limpeza de dados. Exigir o mesmo UID, os bytes auditados da `.9`, as linhas carregadas pelo repositório de chat, o PNG idêntico e decodificável, onboarding concluído e XP preservado.

## Limite da base de atualização

A consulta somente leitura do Drive confirmou a `.8-poco` entregue: **79.274.259 bytes**, SHA-256 `fcb8b8dc580b629e994bfd46becefe46cbde227787982a7afa204477fead23ca`. Essa consulta mede os metadados do Drive, não coloca o APK no runner. O ensaio recompila a fonte histórica `00039bc7385dc2c580502b30c064219802ab200c`. Só a autorização de montagem na cópia temporária do Gradle é adaptada ao job sem entrega, e os insumos nativos vêm da mesma fonte verificada. Se o hash da recompilação diferir, o ensaio prova a atualização apenas sobre **essa base recompilada**, não sobre o arquivo entregue. O resultado registra o hash usado e a comparação.

Mesmo um ensaio aprovado usa emulador x86_64 com tradução arm64 e dados sintéticos, não POCO físico, conversas do dono nem Agnes real. Não autoriza uso de conta, publicação ou instalação no telefone. PR aberta, sem merge.
