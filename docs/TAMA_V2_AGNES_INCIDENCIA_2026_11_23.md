# Agnes Image 2.1 Flash: homologação física reprovada

**Incidência crítica aberta.** Relato do proprietário de 23/11/2026, POCO Android, TAMA V2 Test `1.0.9-tama.1-teste.5`, referência [`196d171`](https://github.com/DaniloXPTEAM/tama-v2/commit/196d171). A evidência física prevalece sobre os CIs anteriores: o cenário abaixo não foi aprovado e não há prova de envio à Agnes.

## Cenário exato relatado

Enviar uma imagem anexada pela conversa, com este texto, sem reformulação:

> use a mesma modelo com a mesma roupa em outro ambiente

Resultado: **Entender imagens anexadas · Rota: nenhuma**. O app voltou a pedir gratuidade confirmada e permissão automática de candidatos de visão. O teste isolado deve usar o caminho normal de anexo e envio do compositor, com um PNG sintético no lugar da foto particular. Não usar a ferramenta de edição direta como substituto dessa entrada.

| Falha | Observação | Resultado necessário |
|---|---|---|
| F01 | Transformação com referência caiu em leitura/visão. | Classificar a frase exata como edição com referência. Pedidos para ler, descrever ou interpretar continuam em visão. |
| F02 | Exigiu gratuidade confirmada no fluxo de visão. | Depois de escolher a edição Agnes autorizada, não voltar ao filtro genérico de visão ou de gratuidade. Isso não autoriza outros modelos, leitura de imagens ou operações pagas sem consentimento. |
| F03 | O diálogo específico e o editor não foram alcançados. | Selecionar `agnes-image-2.1-flash`, solicitar autorização para enviar a referência original e, após permitir, exibir o resultado na conversa. Nenhum envio sem autorização. |

## Como fechar a regressão

1. Reproduzir o desvio do candidato `.5` pelo caminho do compositor, sem reenviar a foto do proprietário nem repetir a homologação física.
2. Testar a interpretação com a frase exata e controles de leitura. Manter a edição na rota nativa Agnes já existente, sem alterar a arquitetura ou a elegibilidade de outros provedores.
3. Em emulador descartável, sem saída para provedores, provar que o diálogo de edição vem antes do envio. Negar deve resultar em zero POST; permitir deve resultar em um POST simulado com o ID exato e os bytes originais. Conferir o contrato Agnes Studio v4 e a exibição do resultado na conversa. A simulação não substitui nova homologação física.

Pip/Habitat é uma frente separada. Este registro não muda código de integração, chave, preço, assinatura ou permissão de distribuição. Não usar credenciais reais nem publicar APK para esta incidência sem autorização específica.
