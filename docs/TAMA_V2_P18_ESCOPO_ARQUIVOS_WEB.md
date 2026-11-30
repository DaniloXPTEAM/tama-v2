# P18: escopo dos arquivos no Web embutido

**Escopo: runtime Python no host e Web embutido.** Este recorte alinha a Biblioteca, o visualizador, anexos de chat e novos cartões de artefato. Não muda o fluxo de [PDF por página](TAMA_V2_P18_PDF_LOCAL.md) nem refaz a [captura de texto do navegador](TAMA_V2_P18_CAPTURA_NAVEGADOR.md).

## O que mudou

- A Biblioteca só percorre caminhos visíveis do workspace. Ela não entra em `browser-profile`, `node_modules`, `__pycache__`, `venv`, diretórios ocultos ou no `data_dir` privado dentro do workspace. O layout padrão `<data_dir>/workspace` continua funcionando. Se `agent.workspace` e `data_dir` apontarem para o mesmo diretório, configure um workspace separado para exibir arquivos.
- Abertura, download e texto de PDF só aceitam arquivos regulares no mesmo escopo. Caminhos ocultos, links simbólicos, links físicos e junções não são arquivos disponíveis nesse Web. A assinatura de um link autentica aquele caminho, mas não o inclui no escopo. O endpoint de texto de PDF ainda exige Bearer quando a autenticação está habilitada.
- Os três modos de emissão de cartões, por varredura, por resultado explícito ou pelo caminho informado pela ferramenta quando a varredura excede o limite, aplicam a mesma política. Cartões antigos não são removidos do histórico, mas não dão acesso a um caminho agora excluído.
- Anexos e uploads usam o mesmo escopo. Um upload comum continua em `attachments/<data>/`, com sufixo em caso de nome repetido, sem sobrescrever o primeiro arquivo. Se o destino estiver excluído, a gravação não é iniciada.

Esta é a política de caminhos das superfícies de arquivo do runtime, não um novo sandbox. Ela não muda as permissões das ferramentas locais, nem promete isolamento contra substituições concorrentes por outro processo que possa alterar o workspace.

## Verificar sem provedor

```sh
python -m pip install -e '.[dev,browser]'
python -m playwright install chromium
python -m pytest -q tests/test_workspace_files.py tests/test_browser_capture.py tests/test_browser.py tests/test_holds.py tests/test_server.py tests/test_attachments.py tests/test_tools.py tests/test_sentinel.py tests/test_docs_markup.py -m 'not live'
cd web && npm ci && npm run check && npm run build
```

A fixture usa um workspace temporário com documentos normais, um PDF sintético e marcadores nas pastas internas. Na base, a listagem incluía `browser-profile` e o `data_dir` interno. A regressão exige que a Biblioteca só liste os documentos normais; confere abertura e bytes baixados, recusa com Bearer e com link assinado, texto de PDF, envio de anexos e emissão dos cartões. Os testes de captura reaproveitam Chromium e `MockLLM`; um `skip` não comprova o fluxo.

Para conferir a interface, sirva o Web compilado pelo próprio runtime, com um `data_dir` de teste dentro de um workspace descartável. Na Biblioteca, abra e baixe um TXT, um PDF e uma imagem, e compare os bytes com os originais. No PDF, cheque **Page text**. Escreva uma nota com um `MockLLM` e confira a abertura e o download pelo cartão. Recarregue o chat para confirmar que o cartão permanece. Não use perfil real nem credenciais de provedor.

A jornada passou com FastAPI e Chromium em host. No arquivo de teste `Revisão #1.txt`, um Chromium iniciado no locale `POSIX` sugeriu `download`, embora os bytes e o cabeçalho `Content-Disposition` estivessem corretos. Ao iniciar o mesmo Chromium com `LC_ALL=C.UTF-8`, o nome sugerido passou a ser `Revisão #1.txt` sem mudar o servidor nem o Web. Para reproduzir a checagem do nome, use um locale UTF-8 instalado no host. A preferência de idioma da página não substitui o locale do processo.

**Fora deste recorte:** download binário iniciado pelo navegador, coberto separadamente pelo [download explícito no host](TAMA_V2_P18_DOWNLOAD_NAVEGADOR.md). Automação do computador, P27/C1 externo, APK, WebView e POCO também não foram executados aqui. Android e P21 não foram retestados. P18 segue parcial.
