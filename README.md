# Bastão

Aplicativo Android que é a extensão de campo do [Inventário de Brincos](https://github.com/TheKing1248/inventario-brincos), o programa do computador. Abre com os mesmos três botões: **Estoque de brincos**, para o que ainda não está no gado, **Manejo com gado**, para tudo que se faz no animal, e **Pontos da fazenda**, para marcar cochos, porteiras e cercas com o GPS. O que é feito no campo fica no celular e depois vai para o computador, que é o principal e decide o que entra.

## ⬇️ [Baixar o aplicativo (versão 0.22)](https://github.com/TheKing1248/app-bastao/raw/main/apk/bastao-0.22.apk)

Abra este link no celular Android. Depois toque no arquivo baixado e autorize a instalação. Ele entra por cima da versão anterior, e os dados continuam.

Depois de instalado, **o aplicativo se atualiza sozinho pelo GitHub**: quando sai versão nova, aparece o botão **Atualizar** no alto da tela inicial. Veja [Atualizar o aplicativo](#atualizar-o-aplicativo).

![Telas do aplicativo](docs/imagens/telas.png)

**Versão atual: 0.22.** O alto das telas tem dois botões iguais, **Bastão** e **Balança**, cada um com o seu menu, com situação, bateria e sinal. O aplicativo **aprende a ler a balança Datamars / Tru-Test S3** pelos pesos que você digita no trabalho, e só passa a pegar o peso sozinho depois do seu sim. Tem o botão **Balança** em todas as telas e a tarefa **Só pesar**, para animais sem número. Contém a 0.20 (Histórico de manejos como telas) e a 0.19 (venda de gado). O formato do peso da S3 no Bluetooth não é público, e nada disso foi provado ainda com a balança de verdade. O que mudou em cada versão está em [VERSOES.md](VERSOES.md).

**Testado com o bastão PecFort CT, azul e branco:** leitura dos brincos por Bluetooth. As tarefas novas, a troca com o computador e o apagamento da memória do bastão só foram testados em simulação.

| Documento | Conteúdo |
|---|---|
| Este README | O que é, como usar e como gerar o APK |
| [Documento técnico](docs/DOCUMENTO_TECNICO.md) | Como funciona por dentro e por quê: bastão, código de verificação, banco, arquivo de transferência, limites |
| [Versões](VERSOES.md) | O que mudou em cada versão |

## O que faz

- **Atualiza-se pelo GitHub:** avisa quando sai versão nova, baixa, confere o arquivo e abre a instalação para você confirmar.
- Conecta ao bastão por Bluetooth e reconecta sozinho. Fora da tela, desiste depois de 10 minutos sem o bastão, para poupar a bateria, e procura de novo quando você volta ao aplicativo.
- A cada conexão, **acerta a hora do bastão** pela do celular e mostra a **bateria** dele. Para acertar na hora que quiser e ver o resultado: **Bastão → Acertar data e hora**.
- Mostra e guarda a **temperatura** do animal, quando o chip mede.
- Confere o **código de verificação** de cada leitura e recusa as que chegaram com erro.
- **Entrada, Saída e Conferência** de brincos, com as mesmas regras do programa do computador.
- **Brincos:** consulta por leitura ou busca, com situação, lote e local.
- Aceita **informações extras** por brinco: número visual, descrição, local ou pasto e observação.
- **Conta o rebanho** por fazenda ou lote: cada leitura diz qual é o animal, já conta e mostra quantos faltam. Também conta **do zero**, sem ter recebido nada do computador, e cadastra os animais novos.
- **Registra os manejos:** IATF com D0, D8 e D10, remédio, vacina, cura, pesagem, diagnóstico de gestação, parto, monta, cio, aborto, ordenha e o resto do que o Fertili 360 pede. Tudo fica no **perfil do animal**, com categoria, sexo e idade.
- **Listas de manejos:** cada animal que passa recebe a lista toda, como "Compra de gado". Dá para mudar a lista no meio do trabalho.
- **Vende o gado:** cada animal lido entra na venda com o peso, e o app soma quilos, arrobas e valor. O computador dá a baixa.
- **Liga na balança Datamars / Tru-Test S3** junto com o bastão: lê o brinco, pega o peso firme e segue para o próximo, na venda e na pesagem do manejo.
- **Só pesa**, sem brinco nem número: um peso depois do outro, com contagem, total e média.
- **Pede confirmação antes de gravar**, se você ligar essa opção.
- **Troca o brinco** perdido ou estragado, e o animal continua com o mesmo histórico.
- **Marca os pontos da fazenda com o GPS:** cocho de água, cocho de ração, cocho de sal, porteira, curral, represa, poço, cerca e o que mais você escrever. Eles vão para o mapa do computador.
- **Mostra um mini mapa** com os pontos e onde você está, sobre o mapa do OpenStreetMap, que pode ser **baixado para usar sem internet**.
- **Recebe do computador** o estoque de brincos e o rebanho, e mostra de quem é cada chip lido.
- **Sincroniza com o computador por Bluetooth**, direto, ou por um arquivo: sessões, informações extras e contagens. O computador confere e decide o que muda no banco dele.
- **Confere todo arquivo trocado com o computador.** Se um byte mudar no caminho, o arquivo é recusado, e nada muda.
- **Apaga as leituras guardadas no bastão**, se você pedir e confirmar.
- Usa as mesmas cores, letra e frases do programa do computador.
- Funciona sem internet. Ela só serve para trazer o fundo do mapa.

## Como usar

1. Instale o APK da pasta [apk](apk/), que tem sempre a versão atual, e autorize a instalação de fora da Play Store.
2. Deixe o bastão no modo **BLE** e ligado. Toque em **Bastão**, no alto, depois em **Conectar**, e escolha o bastão na lista. Não precisa parear. Até o Android 11, a localização do celular precisa estar ligada para a busca funcionar.
3. Escolha um dos botões, depois a tarefa no alto, e passe o bastão. **Início** volta aos botões. Os **Pontos da fazenda** não usam o bastão. O que estiver aberto continua aberto.

| Estoque de brincos | O que faz |
|---|---|
| **Entrada** | Põe brincos no estoque. **Lote e local** valem para as próximas leituras. |
| **Saída** | Tira brincos do estoque, com o motivo: removido, vendido, morto ou perdido. |
| **Conferência** | Confere os **brincos do estoque**. Não muda nada. |
| **Brincos** | Consulta um brinco. Não grava nada. |

| Manejo com gado | O que faz |
|---|---|
| **Contagem** | Conta os **animais do rebanho**, de uma fazenda ou lote. |
| **Manejo** | Registra o que foi feito em cada animal. |
| **Vender** | Vende o gado, com o peso da balança. |
| **Só pesar** | Pesa animais sem brinco nem número. Não mexe no cadastro. |
| **Animais** | Diz de quem é o brinco, mostra o rebanho e troca brinco. Ler só consulta. |

Um brinco lido na tela inicial só é consultado: o app abre **Animais** se ele está num animal, ou **Brincos** se não está.

A cor da tela é a resposta:

| Cor | Significado |
|---|---|
| Verde | Deu certo |
| Roxo | Saiu do estoque |
| Amarelo | Já tinha sido lido, ou nada mudou |
| Vermelho | Leitura com erro, brinco não cadastrado ou que consta fora do estoque |

4. Toque num brinco da lista para preencher as informações extras ou apagar a leitura. Apagar desfaz o que ela mudou.
5. **Digitar** serve para o brinco sem chip ou quando o chip não lê.
6. Toque em **Finalizar** quando terminar. A sessão fica na lista: toque nela para ver o resultado, continuar lendo ou apagar.

O chip que mede temperatura mostra o valor junto com o número. O que se usa menos fica no **•••**, e a última linha dele diz a versão do aplicativo.

### Contar o rebanho

1. Em **Contagem**, toque em **Nova contagem** e escolha a fazenda e, se quiser, o lote. Se ela não estiver no celular, escreva o nome: não precisa receber nada do computador antes.
2. Passe o bastão. A tela mostra o animal, a categoria, o lote e quantos faltam. Com **Cadastrar animais novos** marcado, o chip desconhecido vira um animal novo daquele lugar. Desmarcado, ele aparece em vermelho.

| Cor | Significado |
|---|---|
| Verde | Contado |
| Amarelo | Já foi contado, ou é de outro lote ou fazenda |
| Vermelho | Leitura com erro, chip sem animal cadastrado, ou o animal consta como vendido, morto ou desaparecido |

3. Animal sem chip: toque em **Digitar** e informe o brinco numerado ou a marca de fogo. Ou abra **Faltam** e toque no animal.
4. Leitura por engano: toque nela na lista para tirar.
5. Brinco perdido ou estragado: toque em **Trocar brinco**. A contagem continua de onde estava.
6. Toque em **Finalizar**. O app guarda a lista de quem faltou e oferece o envio ao computador.

### Registrar um manejo

![Telas do manejo](docs/imagens/manejo.png)

1. Em **Manejo**, toque numa **lista guardada**, ou em **Novo manejo** para começar com um só. Data anterior serve para lançar o que já foi feito.
2. Passe o bastão. Cada animal recebe todos os manejos da lista, e a tela diz o que foi gravado nele. Sem chip, toque em **Digitar** e escreva a marca de fogo ou o número do brinco. Se houver mais de um animal com o número, o app pergunta qual é.
3. Alguns manejos perguntam algo de cada animal, como o peso ou o número da cria. Ele só é gravado depois da resposta, e **Pular** desiste dele. No **diagnóstico**, toque em **Prenha** ou **Vazia**, ou em **Prenha, com os dias…**.
4. Toque em **Finalizar** e, quando puder, sincronize.

**Ao finalizar** não há pergunta: a tela mostra o resumo do trabalho, com quantos animais passaram, o peso médio e, se for o caso, **Faltaram 2 do lote Engorda**. **Faltaram N** lista quem é do lote e não passou, **Continuar** reabre o trabalho e **Pronto** volta para o começo.

**Histórico:** o botão **Histórico**, na tela de Manejo, abre uma tela com um cartão por **dia de curral**. O que foi feito junto fica num cartão só, como "Raiva · Polivalente · Pesagem", com o número de animais em destaque. Em cima, **Tudo**, **Vacina**, **Pesagem** e os outros tipos já usados filtram a lista: a última aftosa aparece com um toque. O que o computador ainda não recebeu leva o selo **Falta enviar**. Depois da sincronização, o Histórico mostra também os manejos lançados no computador.

- **Tocar no dia** abre o resumo (animais, peso médio, prenhas e vazias) e a lista dos animais, cada um com o que recebeu.
- **Tocar no animal, ou passar o bastão nele**, abre a **ficha**: o número bem grande, o último peso, quanto ganhou desde a pesagem anterior e um cartão para cada dia em que passou no curral. Com a ficha aberta, outro animal lido troca a ficha. Sem manejo aberto, o bastão lido na tela de Manejo também abre a ficha, sem gravar nada.
- **Voltar** (o botão ou o do Android) desce uma tela de cada vez.
- **Quem faltou** vale para os lotes em que pelo menos a metade passou, e só nos 7 dias seguintes, porque usa o lote de hoje.

![Registros novos](docs/imagens/registros.png)

- **Mais manejos…** traz monta natural, escore corporal, tônus uterino, ovários, muco, genética, ordenha, cio, aborto, castração e desmame. **Outro** aceita o nome que você quiser.
- **Mudar a lista:** toque em **Mudar…** e ligue, desligue ou acrescente manejos. **Vale para os próximos animais**, até mudar de novo. As listas já usadas ficam lado a lado: um toque troca de uma para a outra.
- **Mudar um animal só:** toque nele na lista e em **Mudar só este animal**.
- **Listas prontas:** em **Novo manejo → Nova lista…**, ou no computador, de onde vêm na sincronização. Podem ter lote, vacinas, remédio, brinco de mosca, uma etapa de IATF e o que mais você escrever. Uma lista com dois ou mais manejos é guardada sozinha quando o trabalho termina.
- **Trocar brinco:** em **Animais**, na **Contagem** ou no **Manejo**, toque em **Trocar brinco**, diga o animal e se o antigo foi **perdido** ou está **estragado**, e leia o novo. O histórico continua no mesmo animal, e o brinco antigo fica anotado nele. Serve também para pôr o primeiro chip num animal que só tem número.
- **IATF:** depois do D0, ela aparece na lista com a próxima etapa e a data. Toque nela para lançar o D8 e o D10. **Faltam** mostra quem passou no D0 e ainda não passou na etapa.
- **Chip sem animal:** o perfil é criado na hora, com a fazenda e a "categoria dos sem perfil".
- **Perfil:** toque no animal e em **Abrir o perfil**, ou use **••• → Procurar animal**. Em **Editar perfil** dá para escrever categoria, sexo, idade, raça e marca de fogo.
- **Engano:** toque no animal da lista e em **Tirar deste trabalho**.

### Vender gado

![Telas da venda](docs/imagens/venda.png)

1. Em **Manejo com gado → Vender**, toque em **Nova venda**. Diga a fazenda, o comprador e o preço: por arroba, por quilo vivo ou por cabeça. O preço pode ficar para depois.
2. Passe o bastão com o animal na balança. A tela fica **verde** com o peso, e ele já está na venda. Sem balança, digite o peso.
3. Toque em **Finalizar** e, quando puder, sincronize. O computador dá a baixa dos animais como vendidos.

- Quem entrou sem peso aparece como **Ainda sem peso**. Toque nele para pesar de novo, digitar ou tirar da venda.
- Preço, comprador, data e documento mudam em **Combinado da venda**. O rendimento de carcaça começa em 50%.
- Venda finalizada que ainda não foi enviada pode ser corrigida ou apagada.

### Só pesar, sem número

![Telas da pesagem sem número](docs/imagens/pesar.png)

1. Em **Manejo com gado → Só pesar**, toque em **Nova pesagem**. O nome é opcional.
2. Suba o animal. Quando o peso firmar, ele vira o **animal 1**, e a tela fica verde. Deixe a balança esvaziar e suba o próximo. Sem balança, toque em **Digitar o peso**.
3. Toque em **Finalizar** e, quando puder, sincronize. A pesagem aparece no computador, em **Só pesar → Pesagens feitas**.

- Um brinco lido aqui não é gravado. Para pesar com brinco, use **Manejo**.

### Usar a balança

1. Deixe a balança em **quilos** e ligada. Toque em **Balança**, no alto de qualquer tela, depois em **Conectar**, e escolha a S3. O botão mostra se ela está ligada e o peso. No menu ficam a situação, a bateria (se ela informar), o sinal, o registro e **Desconectar**. O bastão continua ligado: os dois funcionam juntos.
2. Numa venda ou num manejo com pesagem, leia o brinco. Quando o peso firmar, o app grava e fica pronto para o próximo animal, sem você tocar no celular.
3. **Um peso serve para um animal só.** O próximo só vale depois que a balança esvaziar.

**Pedir confirmação**, no **•••**, liga ou desliga a pergunta antes de gravar cada animal. Desligada, o app grava direto.

**Na primeira vez**, o app pode ainda não saber ler a balança, e aparece "Digite o peso do visor: o app está aprendendo". Trabalhe normalmente, digitando o peso. Depois de três animais com pesos diferentes, ele mostra os pesos que bateram e pergunta se pode passar a pegá-los sozinho. Se um peso vier errado, toque na balança e em **Voltar a digitar o peso**.

O primeiro peso que o app lê de uma balança nova sempre pede a sua conferência com o visor. Se ele não conseguir aprender, **Balança → Registro da balança → Compartilhar** manda o que ela enviou, para o app ser acertado.

### Marcar os pontos da fazenda

![Telas dos pontos](docs/imagens/pontos.png)

Os pontos das imagens são inventados, e o fundo do mapa é um exemplo de outro lugar.

1. Em **Pontos da fazenda**, permita a **localização exata** e ligue a localização do celular. O app pede o que faltar.
2. Fique ao lado do cocho ou da porteira e toque no botão dele. Tela **verde**: marcado.
3. Se o GPS ainda não está preciso, aparece **Fique parado**: o ponto é marcado sozinho quando a precisão melhora.
4. Se quiser, toque em **Pôr observação**, como "arrumar a boia". **Desfazer** apaga o último.
5. Quando puder, sincronize com o computador. Os pontos aparecem lá, no mapa.

| Cor | Significado |
|---|---|
| Verde | Marcado, com erro de até 10 metros |
| Amarelo | Marcado, mas pouco preciso: erro de 10 a 50 metros |
| Vermelho | Não marcou: 2 minutos sem sinal que sirva. Vá para um lugar aberto |

- **Outro…** traz bomba d'água, caixa d'água, casa, cerca quebrada, galpão, mata-burro, nascente e ponte, e aceita o nome que você escrever.
- Toque num ponto da lista para ver no mapa, alterar ou apagar. Depois de enviado, ele só muda no computador.
- Com mais de uma fazenda no celular, o app pergunta em qual você está. Com uma só, usa ela.
- Não precisa de internet para marcar. O GPS só fica ligado com esta tela aberta.
- Embaixo da precisão aparecem a força do sinal e quantos satélites estão em uso. Toque ali, ou em **••• → Detalhes do GPS**, para ver coordenadas, altitude e satélites de cada sistema.
- A cerca é marcada como um ponto, e não como uma linha.

### Usar o mapa

- O **mini mapa** acompanha você: a bolinha azul é onde você está. Toque nele para abrir.
- **Aberto:** arraste, aproxime com dois dedos e toque num ponto para ver o que é. O **alvo** volta para onde você está. Numa tela pequena, o mapa abre pelo botão **Mapa**.
- **Para usar sem internet:** com Wi-Fi, abra o mapa e toque em **Baixar mapa**. Aparece um quadro: arraste os cantos para mudar o tamanho, arraste o mapa ou use dois dedos para pôr a fazenda dentro dele, e toque em **Baixar esta área**. O tamanho em km aparece em cima; se passar do limite, o quadro fica vermelho. Se a internet cair, baixe de novo: continua de onde parou.
- **Apagar os mapas:** **••• → Mapa para usar sem internet…** mostra quanto ocupam e apaga todos. Os pontos continuam.
- O que você já viu também fica guardado, até 30 MB.
- **Sem mapa nenhum,** os pontos aparecem do mesmo jeito, em escala e com o norte para cima.
- O fundo mostra o que alguém já desenhou no [OpenStreetMap](https://www.openstreetmap.org): estradas, rios, matas. Não é foto de satélite, e na roça pode haver pouca coisa.

### O que falta enviar ao computador

Quando há algo feito no celular que o computador ainda não recebeu, a **tela inicial** mostra uma faixa amarela, **Falta enviar**, com o que é (por exemplo "2 manejos · 1 contagem") e o botão **Sincronizar**. Com tudo em dia, a faixa não aparece. Na tela de Manejo, o botão **Sincronizar** aparece no lugar de Procurar enquanto houver manejo a enviar.

Os outros caminhos estão em **••• → Computador…**: a janela diz o que falta enviar e quando foi a última troca, e tem **Sincronizar por Bluetooth**, **Enviar arquivo ao computador**, **Receber arquivo do computador** e **Salvar arquivo no celular**. Salvar não grava arquivo vazio.

### Sincronizar por Bluetooth

É o jeito mais prático: manda o que foi feito no campo e traz o que há de novo no computador, de uma vez.

1. No celular, toque em **••• → Enviar, receber e backup… → Sincronizar por Bluetooth**. Aparece um código de 4 números.
2. No computador, clique no **ícone do celular** e em **Sincronizar**. Confira se o código é o mesmo e clique em **É este**.
3. No celular, toque em **Permitir** e deixe os dois perto até a tela mudar de cor.

Se a conexão cair, sincronize de novo: nada se perde e nada é duplicado. O bastão pode continuar conectado.

### Mandar por arquivo

1. Toque em **••• → Enviar, receber e backup… → Enviar arquivo ao computador** e escolha Bluetooth, WhatsApp, e-mail ou Drive. O que estiver em andamento é finalizado, depois de você confirmar.
2. No computador, abra o Inventário de Brincos, clique no **ícone do celular** e em **Trazer arquivo**.

Para receber por Bluetooth no Mac, ligue antes **Ajustes do Sistema → Geral → Compartilhamento → Compartilhamento Bluetooth**.

Pode enviar quantas vezes quiser: nada é duplicado. Se um brinco mudou no computador depois da leitura no campo, vale o que está no computador, e ele avisa.

### Trazer por arquivo

1. No computador, clique no **ícone do celular** e em **Levar arquivo**. Mande o arquivo por WhatsApp, e-mail ou Drive.
2. No celular, toque em **••• → Enviar, receber e backup… → Receber arquivo do computador** e escolha o arquivo. A tela verde diz que ele foi conferido. A vermelha diz que foi recusado, e nada muda.

Também dá para abrir o arquivo direto do WhatsApp ou de outro aplicativo. Nesse caso, o app pergunta antes de trocar o rebanho.

O que foi feito no celular e ainda não chegou ao computador continua no celular.

**Atualize os dois programas juntos:** o app só troca arquivos com o Inventário de Brincos que usa a versão 7 do formato, que é a da [página principal dele](https://github.com/TheKing1248/inventario-brincos). Com uma versão diferente, o arquivo é recusado com aviso, e os dados continuam onde estavam.

### Apagar as leituras do bastão

**Bastão → Apagar as leituras do bastão…** mostra quantas leituras estão guardadas na memória do bastão e pede confirmação. **Não dá para desfazer**, e o app não copia essas leituras antes. O que já está no app continua nele.

## Atualizar o aplicativo

Uma vez por dia, com internet, o Bastão olha neste repositório se saiu versão nova. Não precisa de cabo nem de computador.

1. Quando há versão nova, aparece o botão **Atualizar** no alto da tela inicial. Para olhar na hora: **••• → Procurar versão nova**.
2. O aplicativo mostra o que mudou. Toque em **Atualizar**.
3. Ele baixa o arquivo e **confere se chegou igual ao publicado** (SHA-256). Se não conferir, nada é instalado.
4. O Android abre o instalador. Na primeira vez, ele pede para **permitir que o Bastão instale aplicativos**: permita e volte. Depois, toque em **Atualizar** na pergunta do Android.

A versão nova entra por cima da anterior. **Os dados continuam no celular.** Se a versão nova mudar a troca com o computador, o aplicativo avisa antes: sincronize, e atualize também o programa do computador.

Sem internet, nada acontece e nada é avisado. O aplicativo nunca instala sozinho: quem confirma é sempre você.

### Como uma versão é publicada

| Passo | Quem faz |
|---|---|
| O número da versão sobe em `app/build.gradle.kts`, e a entrada dela entra em [VERSOES.md](VERSOES.md) | Quem altera o código |
| Testes, montagem do APK e assinatura com a chave do dono | O GitHub, em [`.github/workflows/publicar.yml`](.github/workflows/publicar.yml) |
| `apk/bastao-X.Y.apk` e `apk/versao.json` no mesmo ramo | O GitHub, com [`ferramentas/publicar.py`](ferramentas/publicar.py) |
| O aplicativo instalado lê `apk/versao.json` da `main` | O celular |

`apk/versao.json` diz o número da versão, o nome do arquivo, o tamanho, o SHA-256, o formato da troca com o computador e as novidades, que vêm de VERSOES.md. Num ramo `claude/…`, o APK assinado também é montado, para instalar pelo cabo e testar antes de ir para a `main`.

### A chave que assina o aplicativo

O Android só aceita uma atualização assinada com a mesma chave da versão instalada. Até a 0.16, essa chave era a de teste, `app/debug.keystore`, que está neste repositório e por isso é pública. A partir da troca, o aplicativo é assinado com uma **chave só do dono**:

- Ela **não está no repositório**. Fica no segredo `BASTAO_CHAVE` do GitHub, que só as montagens deste repositório enxergam, e numa cópia com o dono.
- A troca é feita **sem desinstalar**: cada APK leva a prova, assinada pela chave antiga, de que a nova a substitui. Isso vale do Android 9 em diante. Detalhes em [`ferramentas/assinar.sh`](ferramentas/assinar.sh) e no [documento técnico](docs/DOCUMENTO_TECNICO.md#10-atualização-pelo-github).
- `app/chave.pem` é o certificado da chave nova. É público e serve para conferir a assinatura.
- **Quem perde a chave não consegue mais atualizar o aplicativo instalado.** Seria preciso desinstalar, o que apaga os dados do celular, e instalar de novo. Guarde a cópia em dois lugares.

## Gerar o APK

Com JDK 17 ou mais novo e o SDK do Android 36:

```
./gradlew testDebugUnitTest assembleDebug
```

O APK sai em `app/build/outputs/apk/debug/`.

Esse APK sai assinado com `app/debug.keystore`, a chave de teste, e **não atualiza** um aplicativo já assinado com a chave do dono. Para isso, quem tem a chave usa `ferramentas/assinar.sh`, ou deixa o GitHub montar: basta enviar o código com o número da versão novo.
