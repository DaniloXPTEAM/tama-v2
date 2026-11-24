# Pip e Habitat no TAMA V2 Test

## Escopo atualizado

O Habitat passa a ser o foco da PR #7. A correção da Agnes fica como está, sem novo APK. A barra inferior do Test ganha acesso à rota existente do Habitat. A troca rápida de visual é local ao Habitat: o avatar e os clipes do perfil continuam à parte.

Não editar as seis artes, `AgentAvatar`, `AvatarMotion`, os clipes prontos ou as animações do Pip já usadas pelo Habitat. Não mudar nascimento, morte, XP, necessidades, memória ou cuidados. O APK Normal não recebe o novo percurso. Sem merge, instalação no POCO ou publicação de APK.

## Leitura visual da P1

As seis artes são figuras inteiras em três quartos, com iluminação e sombra pintadas. Pescoço, patas, asas e cauda têm áreas sobrepostas sem pixels escondidos; o estágio final até muda de duas para quatro patas. Na P1, a grade move regiões como cabeça e asas, mas não há articulações, pés plantados alternadamente ou mudança real de ângulo. Mover a silhueta no chão não equivale a animar passos individuais. Também não há um ovo aprovado: Despertar já mostra o Pip nascido; a regra de vida não contém um estado de incubação.

Se o dono quiser mais tarde uma marcha articulada ou um ovo oficial, a proposta é aprovar primeiro um conjunto de vistas do próprio Pip, com camadas completas sob as sobreposições e pivôs por fase, e uma apresentação de ovo separada da regra de nascimento. Não substituir arte ou simular um novo estágio nesta revisão.

## Etapas para verificar

1. **P1.1, chão e profundidade.** Preservar o rig e os clipes, integrar a silhueta ao chão com sombra de contato e perspectiva pequena. Manter cenários e fotos escolhidos.
2. **P1.2, deslocamento na cena.** Delimitar zonas de chão por cenário. Fazer o Pip ir até alvos legíveis no espaço, desacelerar e parar. Não simular colisão com cada pixel da pintura e não chamar o deslocamento de marcha articulada.
3. **P1.3, comportamento.** Um estado por vez, levando em conta fase, energia, humor, vínculo e curiosidade. O Pip observa, explora e descansa; eventos do agente têm precedência. Pausar fora de cena e respeitar a opção de redução de movimento do Android.
4. **P1.4, acesso e interação.** Ícone Habitat junto às abas inferiores, seletor de visuais existentes, toque e carinho cosméticos, convite pelo chão. Cuidados reais continuam nos controles já existentes.

## Evidência

Verificar com dados sintéticos no Android isolado: pelo menos um minuto no Habitat sem toque, resposta ao toque e ao carinho, retorno, trabalho e resultado, baixa energia, preservação do estado e pausa da animação. Registrar separadamente CPU do processo, memória e quadros no emulador, sem extrapolar para um aparelho físico. O vídeo do ovo fica condicionado a uma apresentação aprovada; imagens estáticas e testes no host não substituem gravação do app.

## Registro de execução

- `9bf69f9`: chão, perspectiva, trajetos, interações, acesso inferior e visuais do Habitat. O seletor mostra as quatro imagens que já vinham no app, além de Pip e perfil. Não executa a adoção do Studio.
- `fd0d713`: a sombra não é redesenhada só porque o corpo respirou. A posição é atualizada quando o pet se desloca, e a sombra, quando há deslocamento, elevação ou um sinal de interação. O exportador guarda só a trilha de vídeo.
- `30a4487`: testou a hipótese de o aviso estar sobre os botões e ajustou a recuperação dos cortes compactos. Nenhuma mudança na fonte do app em relação a `fd0d713`.
- `a7daa47`: a revisão do vídeo mostrou que nome, nível e XP podiam encobrir Pip. A faixa passou para fora da cena também na ampliação, sem redesenhar ou reanimar o personagem.
- A execução final do `a7daa47` passou 120 testes JVM e 19 no Android isolado. Os dois vídeos, de 60,00 s e 19,92 s, mostram a faixa fora da cena. `gfxinfo` ainda mostra jank alto no renderer em software.
- Resultados, métricas, regressões e vídeos ficam no [MD principal](../TAMA_V2_HABITAT.md#verificação). Ficam fora deste recorte uma marcha articulada, o ovo sem arte aprovada e a medição em aparelho físico.
