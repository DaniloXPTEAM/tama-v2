# P18: PDF por página no runtime local

**Escopo: documentos → agente → artefato no runtime Python e no Web embutido.** É um recorte do P18, não o aceite do P18 inteiro nem homologação Android. O Web é servido pelo próprio runtime. O pareamento Web externo do P27 continua separado.

## Usar

No chat Web, anexe um PDF e peça, por exemplo, “Use a página 61 para criar um relatório Markdown”. O agente recebe o caminho do anexo e o parâmetro `page` está disponível no `files` (`action=read`). Se a política pedir aprovação, autorize a gravação no cartão já existente. O relatório fica no histórico, pode ser aberto em seu cartão e baixado.

Abra um PDF pelo anexo, por um cartão de artefato ou pela Biblioteca. Em **Page text**, digite o número da página e pressione **Go to page**, ou use as setas. **Original PDF** e os botões de abrir em outra aba e baixar continuam disponíveis. A posição é a página física, começando em 1, não a numeração impressa no documento. PDF com senha, documento ilegível, página em branco ou escaneada e texto cortado têm indicações distintas. Não é OCR.

## Contrato mantido

- A leitura sem `page` continua como prévia, com até 60 páginas e 60.000 caracteres mais o aviso. Uma leitura com `page` devolve só a página pedida, inclusive além da prévia, e informa se cortou seu texto. Ambos usam o mesmo parser da interface. Os limites são de saída, não um limite de tempo ou de memória do parser.
- `GET /api/pdf-text?path=&page=1` recebe um caminho relativo ao workspace, retorna `{page, pages, text, truncated}` e não aceita a assinatura do link do arquivo como autenticação. Com autenticação habilitada, usa o Bearer existente em cabeçalho; o corpo de texto não é cacheável. Não há mudanças de CORS ou de acesso a pastas externas. O texto aparece como texto simples, não como HTML.
- A ferramenta continua usando `Files` e `Sentinel` com a política vigente. O endpoint de visualização não chama modelo nem autoriza gravações. Chamadas de arquivo pela ferramenta integram o fluxo de chat e não criam outro executor ou armazenamento.

## Verificar sem credencial de modelo

```sh
python -m pip install -e '.[dev]'
python -m pytest -q tests/test_attachments.py tests/test_tools.py tests/test_server.py tests/test_docs_markup.py -m 'not live'
cd web && npm ci && npm run check && npm run build
```

A fixture usa um PDF sintético de 61 páginas. Na revisão anterior, pedir a página 61 devolvia ao modelo uma saída iniciada na página 1, sem a frase da última página. O teste HTTP exige que o modelo scriptado receba a página 61 para montar o relatório. Confere também que negar não grava nem gera cartão, e que aceitar uma vez grava e preserva o cartão e os bytes em uma nova instância do runtime.

O pacote incremental de continuidade traz os comandos e capturas da jornada no Chromium com os arquivos Web compilados: upload no compositor, salto para a página 61, página sem texto, aprovação, abertura do relatório, download e reabertura do chat. Nenhum provedor real foi chamado. A validação de WebView no APK atual, navegação pelo navegador do app e ações de computador com escopo continuam pendentes no P18. P21 permanece `NOT_RUN` no Android.
