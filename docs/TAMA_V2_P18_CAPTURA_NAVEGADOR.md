# P18: texto do navegador como artefato local

**Escopo: Chromium do runtime Python no host → texto da página → cartão no chat Web embutido.** Não é uma prova do navegador do APK ou do WebView do aparelho. É um recorte separado do [PDF por página](TAMA_V2_P18_PDF_LOCAL.md), não o aceite do P18 inteiro.

## Usar

Com o extra `nanomuse[browser]`, Chromium do Playwright instalado e `browser.enabled=true`, selecione `browser.backend="playwright"`. No chat, peça para abrir um URL HTTP(S) e salvar o texto como arquivo. O agente usa `browser(action="navigate", url=...)`, depois `browser(action="capture_text", url=...)` com o URL final devolvido na navegação. Confira o cartão do Sentinel: a gravação tem aprovação separada, **Allow once** ou **Deny**, sob a política padrão. Uma regra explícita de Sentinel ainda pode autorizar ou negar a ação.

O arquivo `web-capture-*.txt` aparece no cartão da conversa e na Biblioteca. Abra para ler ou use **Download** no visualizador. O nome é gerado no workspace e não substitui arquivos existentes. Salvar não abre outro endereço, não repete a requisição da página e não recebe um caminho de destino do agente ou do site. É texto simples UTF-8; inclui até 60.000 caracteres do corpo renderizado e avisa em caso de corte. Não captura HTML, subdocumentos em iframes, imagens ou arquivos binários. Texto visível pode conter dados privados, inclusive em uma sessão autenticada: revise antes de salvar.

## O que a confirmação significa

- `navigate` no Playwright devolve erro ao observar um HTTP 4xx/5xx no documento principal. O cartão do navegador continua disponível para inspeção humana, mas o corpo do erro não entra como texto de uma leitura bem-sucedida.
- A captura precisa de `navigate` com HTTP 2xx confirmado na mesma conversa, do mesmo documento e URL. A recarga, mudança de documento ou navegação sem confirmação não herda a prova anterior. Se o navegador não puder confirmar o documento ou não houver texto visível, não há arquivo nem cartão. HTTP 2xx confirma transporte, não a veracidade nem a identidade do conteúdo no site.
- A captura respeita a pausa de controle humano e revalida a página antes de gravar. O cartão anuncia só o arquivo que a ferramenta terminou nesta conversa, não arquivos de outras ações que surgiram durante a aprovação. O workspace e a API de arquivos continuam compartilhados conforme a configuração anterior; o cartão não cria uma nova permissão de acesso.

## Verificar sem provedor

```sh
python -m pip install -e '.[dev,browser]'
python -m playwright install chromium
python -m pytest -q tests/test_browser_capture.py tests/test_browser.py tests/test_holds.py tests/test_server.py tests/test_attachments.py tests/test_tools.py tests/test_sentinel.py tests/test_docs_markup.py -m 'not live'
```

A fixture usa o Chromium real do runtime, com respostas HTTP sintéticas interceptadas, e `MockLLM`. Na revisão anterior, o corpo do 404 chegava ao modelo com resultado de sucesso; a captura dedicada não existia. Os testes verificam o 404, página vazia, recarga com o mesmo URL, outra conversa, tomada de controle, limite com Unicode, gravações sem sobrescrita, negar e permitir uma vez, escopo do arquivo e cartão sem varredura. Os casos Chromium são pulados quando a dependência ou o executável não estão instalados; não conte `skip` como prova de navegador.

O incremento de fontes traz também uma jornada no Web compilado com FastAPI e Chromium separados para a página e para a interface. Não cobre o download binário assíncrono do navegador, o P27/C1 externo, ações de computador, APK, WebView ou POCO. Android e P21 não foram executados nesta rodada.
