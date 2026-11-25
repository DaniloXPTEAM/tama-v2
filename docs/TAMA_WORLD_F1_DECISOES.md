# F1, decisões pendentes do ciclo biológico

Estas decisões são independentes da aprovação das artes e da conferência de fluidez. Nenhuma proposta abaixo foi ativada. `PetWorldTiming` não tem valores padrão. Só a instrumentação fornece a política e o relógio acelerado. Um pet legado com fase `null` continua com sua aparência por XP; a prévia visual não reclassifica nem renomeia esse pet.

## 1. Incubação e novo ovo

**Direção proposta pelo proprietário:** usar **48 h como referência para o futuro padrão**, sem variação por raridade. Após o prazo, o nascimento exige confirmação do jogador. Vencer o prazo, inclusive fora do app, só deixa o mesmo ovo pronto; abrir o Habitat não provoca eclosão automática. Isso não ativa `PetWorldTiming` nem define relógio de produção. A antecedência e o formato do aviso continuam pendentes.

No ensaio, persistir UUID, geração e início/prazo antes de renderizar. A animação começa só depois de confirmar a gravação do nascimento. Voltar ao app não sorteia, não consome outro ovo e não repete a animação. Primeiro ovo apenas para uma instalação sem pet; novo ovo após arquivamento da geração anterior continua proposta, não mudança do memorial.

**Preservar hoje:** a lógica legada mantém 72 h sem alimentar e 72 h de memorial; a nova geração legada já nasce. Não mudar morte, memorial ou prazo do próximo ovo sem decisão expressa. O CI sintético não confirma 48 h reais, aviso com processo morto ou o ninho final.

## 2. Crescimento

**Confirmar:** idades mínimas de filhote → juvenil e juvenil → adulto, contadas desde `bornAt`. Se o pet voltar após passar as duas idades, decidir se já deve aparecer como adulto ou se os marcos de transição precisam de apresentação explícita. O ensaio atual calcula a idade alcançada e não reduz fase; isso ainda não é a regra homologada.

**Preservar:** XP e níveis continuam independentes. A criatura mantém UUID, nome, espécie, traços, elemento, vínculo, datas, higiene, necessidades e histórico. Não sortear outra aparência ao reabrir nem usar ação/XP para definir idade, classe ou espécie. No memorial o crescimento não segue passando do instante de morte. Testar as duas fronteiras, relógio regressivo, processo morto, reentrada e intervalo offline que cruza as duas idades. Falta arte aprovada para as passagens de idade.

## 3. Migração das seis faixas antigas

`PetWorldLifecycle.candidateStage` contém este **mapa candidato do ensaio**, ainda não aplicado como regra a pets reais:

| Faixa antiga de XP | Níveis | Idade candidata |
|---|---:|---|
| Despertar (`AWAKENING`) | 1–4 | Filhote |
| Descoberta (`DISCOVERY`) | 5–9 | Filhote |
| Aprendizado (`LEARNING`) | 10–19 | Juvenil |
| Companheiro (`COMPANION`) | 20–34 | Juvenil |
| Explorador (`EXPLORER`) | 35–49 | Adulto |
| Evoluído (`EVOLVED`) | 50–99 | Adulto |

**Confirmar:** se o mapa deve inicializar a idade uma única vez e como reconciliar a idade do mapa com um `bornAt` antigo (ou que só foi definido na migração legada). Escolher se a aparência antiga se mantém até o próximo marco ou troca para a arte aprovada logo após a migração. As formas antigas permanecem marcos de XP, não seis idades. Não recalcular a fase pelo XP a cada abertura.

**Gate para a implementação:** migração aditiva e idempotente no `PetStore`. O pet está nas preferências; `tama.pet.world` v1 é metadado aditivo, e o histórico v3 lê registros v1/v2. Room guarda o chat, não é uma segunda fonte do pet. Preservar o ID já persistido, geração, nome personalizado, datas, XP, necessidades, histórico, diário, roupa, cenário, avatar e chat. Não converter um pet existente em ovo, reescrever arquivos antigos ou limpar dados. Testar cópias sintéticas com todas as seis faixas, estágio `null` já persistido, memorial vigente/vencido, falha de escrita, reabertura e `install -r` somente em ensaio autorizado com assinatura compatível. O [upgrade anterior](https://github.com/DaniloXPTEAM/tama-v2/actions/runs/45470445008) prova um caminho de atualização sintética, não aprova esse mapa nem substitui os seis casos.
