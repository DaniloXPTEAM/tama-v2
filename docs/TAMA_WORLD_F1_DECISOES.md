# F1, decisões pendentes do ciclo biológico

Estas decisões são independentes da aprovação das artes e da conferência de fluidez. Nenhuma proposta abaixo foi ativada. `PetWorldTiming` não tem valores padrão. Só a instrumentação fornece a política e o relógio acelerado. Um pet legado com fase `null` continua com sua aparência por XP; a prévia visual não reclassifica nem renomeia esse pet.

## 1. Incubação e novo ovo

**Confirmar:** duração da incubação (48 h é a proposta, não um padrão), antecedência do aviso e se, vencido o prazo, o jogador confirma a eclosão ou ela ocorre ao abrir o Habitat. Confirmar se há alguma política por raridade; não usar uma variação enquanto não aprovada. Confirmar o prazo para novo ovo após a morte e quanto tempo fica o memorial.

**Proposta para decidir:** manter eclosão explícita após o aviso, como no ensaio. O primeiro ovo existe só numa instalação sem pet; o próximo, só depois de arquivar a geração anterior. Persiste UUID, geração e início/prazo antes de renderizar. Horário vencido offline deixa o mesmo ovo pronto, não inicia outro nem dispara vários nascimentos. A animação começa apenas após confirmar a gravação do nascimento. Não há animação repetida quando se volta ao app.

**Hoje:** sem política de ensaio, a lógica legada mantém 72 h sem alimentar e 72 h de memorial; a nova geração legada já nasce. O CI do ciclo sintético não confirma 48 h reais, notificações com o processo morto, nem o ninho final. Sujeira não é causa de morte introduzida por esta revisão. Novo ovo após morte não é reprodução.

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
