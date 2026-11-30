# P18: download binário pelo navegador em host

**Escopo: runtime Python com Chromium/Playwright e Web embutido.** Para salvar um arquivo, peça ao agente para baixar o link direto. O agente chama `browser` com `action="download"` e `url`. Na configuração normal do Sentinel, a ação pede aprovação separada, com opção de permitir uma vez, inclusive se o navegador já estiver autorizado para outras tarefas.

- A transferência usa a sessão existente do navegador em uma aba temporária, sem navegar na aba de trabalho. A ação só aceita um link HTTP(S) direto permitido pela política de rede. Ela recusa redirecionamentos, `blob:`, botões que dependem de JavaScript e respostas que abrem uma página em vez de baixar um arquivo.
- O evento inicial de download do Chromium não significa que o arquivo está pronto. O runtime exige uma resposta HTTP 200 e aguarda o término da transferência antes de publicar. A Biblioteca não lista o arquivo temporário. No sucesso, o arquivo completo fica em um diretório novo sob `downloads/`, sem substituir outro com o mesmo nome.
- O cartão vem do resultado da chamada da conversa que pediu o arquivo, não de um callback global nem da comparação do workspace. O mesmo arquivo abre no visualizador e aparece na Biblioteca. Esta atribuição do cartão não torna a Biblioteca privada por conversa.
- Negar, usar Stop antes da publicação, falhar a transferência ou atingir o prazo não produz um cartão de arquivo. Downloads oferecidos pela aba compartilhada, inclusive após um clique, não são mais copiados automaticamente para o workspace. Use o link direto com a ação explícita.

A publicação aceita até 25 MiB por arquivo. Esse limite é verificado no arquivo concluído, não limita os bytes recebidos pelo Chromium. O prazo da transferência usa `browser.timeout_ms` (30 s por padrão, limitado a 60 s nesta ação). O resultado dá ao modelo o caminho, não o conteúdo do arquivo. A gravação reutiliza a [política de caminhos dos arquivos do Web](TAMA_V2_P18_ESCOPO_ARQUIVOS_WEB.md).

## Verificar sem provedor ou site real

```sh
python -m pip install -e '.[dev,browser]'
python -m playwright install chromium
python -m pytest -q tests/test_browser_download.py tests/test_browser_capture.py tests/test_workspace_files.py -m 'not live'
cd web && npm ci && npm run check && npm run build
```

O teste do download não solicitado reproduziu, na base, a sobrescrita de um arquivo existente. Os testes de regressão usam tráfego sintético interceptado e uma origem de teste em loopback que entrega a resposta em duas partes. Conferem que evento sem corpo completo não publica arquivo, que timeout, interrupção, fechamento e redirecionamento não publicam, e que dois pedidos de conversas distintas recebem, cada um, seu próprio arquivo mesmo com nomes iguais. As jornadas do runtime usam `MockLLM`. Um `skip` por falta do Chromium não comprova a transferência.

A jornada do Web compilado servido pelo FastAPI passou em Chromium: **Deny** não criou arquivo nem cartão; **Allow once** criou um cartão de imagem, que abriu e baixou os bytes originais e permaneceu após recarga; a mesma imagem abriu pela Biblioteca. Não foram usados dados pessoais ou credenciais reais.

**Fora do escopo:** APK, WebView, POCO, automação do computador e P27/C1 externo. Não é uma execução do Android/P21 nem o encerramento de P18. Os kits anteriores não foram substituídos.
