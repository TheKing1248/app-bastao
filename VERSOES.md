# Versões

Cada versão tem um número, um instalador (APK) e uma entrada aqui. A mais nova vem primeiro.

## 0.22 (31/12/2026)

- **Bastão e Balança, um menu para cada um:** no alto ficam dois botões iguais, que mostram se cada aparelho está ligado, a bateria do bastão e o peso da balança. **Conectar** passou para dentro do menu.
- **Situação, bateria e sinal** em cada menu, mudando na hora. A bateria da balança só aparece se ela informar.
- As opções do bastão (hora, apagar as leituras, dados recebidos) saíram do **•••** e foram para o menu dele.
- **Ícones com o mesmo traço** em todo o app, e ícones novos para o bastão e a balança.
- Na busca da balança, um aparelho sem nome também aparece, se estiver bem perto.
- Igual no programa do computador 3.2.0. O banco e o arquivo de troca não mudam.

## 0.21 (31/12/2026)

- **O app aprende a balança S3 enquanto você trabalha.** O formato do peso dela no Bluetooth não é público. Com ela ligada, digite o peso do visor: depois de três animais de pesos diferentes, se o app descobrir onde o peso está, ele mostra os pesos que bateram e pergunta se pode passar a pegá-lo sozinho. Não precisa de teste separado.
- **O primeiro peso de uma balança nova é sempre conferido** com o visor, porque ela pode estar em libras. Depois do seu sim, segue direto.
- **Voltar a digitar o peso**, no menu da balança, esquece o que foi aprendido.
- **Só pesar:** tarefa nova no Manejo com gado, para animais sem brinco nem número. Cada peso, da balança ou digitado, vira o animal 1, 2, 3…, com contagem, total e média. Nenhum animal é criado no cadastro. A pesagem vai para o computador na sincronização.
- **Botão Balança** no alto de todas as telas, ao lado do botão do bastão: conectar, ver o peso, registro e desconectar, sem começar um trabalho antes.
- Igual no programa do computador 3.1.0. O banco passa para a versão 10, e os dados continuam. O arquivo de troca segue no formato 7, com o campo opcional `pesagens`. Um programa do computador anterior ignora as pesagens, e elas continuam como não enviadas.
- **Falta provar com a balança de verdade.**

## 0.20 (30/12/2026)

- **Histórico refeito, como telas:** um cartão por dia de curral, com o número de animais em destaque e filtro por tipo (Tudo, Vacina, Pesagem…). Tocar no dia mostra o resumo e os animais; tocar no animal, ou passar o bastão nele, abre a ficha, com o último peso, o ganho e tudo o que já recebeu, por data. Saem as janelas com texto corrido.
- **Fim do manejo com resumo:** sem pergunta, a tela mostra quantos passaram, o peso médio e **quem faltou do lote**.
- **Falta enviar:** faixa amarela na tela inicial, só quando há o que mandar, com o botão **Sincronizar**. Saem as frases de explicação dos três botões.
- O Histórico mostra também os **manejos lançados no computador**, que chegam na sincronização (campo opcional `manejos_feitos`). Com um programa do computador anterior, mostra só o que foi feito no celular.
- **••• → Computador…** no lugar de "Enviar, receber e backup…"; **Salvar arquivo no celular** não grava mais arquivo vazio.
- Contém a 0.19 (venda de gado e balança S3).
- O banco passa para a versão 9, e os dados continuam. O arquivo de troca segue no formato 7.

## 0.19 (30/12/2026)

- **Venda de gado:** a tarefa **Vender**, no Manejo com gado. Cada animal lido entra na venda com o peso, e o app soma quilos, arrobas e valor, por arroba, por quilo ou por cabeça. O computador dá a baixa.
- **Balança Datamars / Tru-Test S3 por Bluetooth**, ligada ao mesmo tempo que o bastão. Lê o brinco, pega o peso firme e segue, na venda e na pesagem do Manejo. Digitar continua valendo.
- **Pedir confirmação**, no **•••**: liga ou desliga a pergunta antes de gravar cada animal.
- **Falta provar com a balança de verdade.** O formato do peso dela no Bluetooth não é conhecido. Se o app não entender, ele avisa, aceita o peso digitado e guarda o que recebeu em **••• → Registro da balança**, para compartilhar.
- O banco passa para a versão 8, e os dados continuam. O arquivo de troca segue no formato 7, com as vendas a mais. A baixa precisa do programa do computador que tem a venda.

## 0.18 (30/12/2026)

- **Manejo num cartão só:** as vacinas e a pesagem feitas juntas aparecem como um manejo, com os animais e tudo o que cada um recebeu, e vão juntas ao computador. O botão **Histórico**, na tela de Manejo, mostra todos os já feitos.
- **Enviar, receber e backup num lugar só:** **••• → Enviar, receber e backup…** (ou o botão **Enviar**) mostra o que falta mandar, quando foi a última troca com o computador e os quatro caminhos: sincronizar, enviar arquivo, receber arquivo e guardar cópia.
- **Corrigido, troca de brinco e perguntas:** uma leitura ruim não apaga mais a troca em andamento nem a pergunta em aberto (peso, diagnóstico). Ler de novo o mesmo animal repete a pergunta.
- **Som e vibração a cada leitura** (liga e desliga em **•••**). O botão do bastão fica amarelo quando ele cai ou a bateria está em 20% ou menos.
- **IATF:** o cartão diz "atrasado N dias" e quantos faltam, e a etapa pela metade continua sendo a próxima. Quem pulou o D8 aparece com "Sem D8".
- **Corrigido, troca com o computador:** animal vendido não é mais confundido com o do rebanho de mesmo número; a fazenda vai com o número dela; o dia do manejo não muda se o fuso do celular mudar.
- Ponto do GPS interrompido avisa em vez de sumir; mapa baixado vazio conta como falha; toque duplo não abre duas janelas; Contagem, Estoque, Animais e Manejo ficam em pé.
- O banco e o arquivo de troca não mudaram (formato 7). O par no computador é o pente fino de 30/12/2026.

## 0.17.2 (30/12/2026)

- **Corrigido:** a 0.17.1 não instalava por cima da 0.17. O Android respondia que o pacote entrava em conflito com o já instalado. Faltava, na troca de chave, deixar a chave antiga como dona das permissões que o aplicativo já tinha declarado.
- É a primeira versão assinada com a chave do dono que atualiza sem desinstalar. Os dados continuam no celular.
- O aplicativo em si não mudou.

## 0.17.1 (30/12/2026)

- **Primeira versão assinada com a chave do dono.** Ela entra por cima da 0.17 sem desinstalar, e os dados continuam no celular.
- Daqui em diante, o Android só aceita atualização do Bastão assinada com essa chave.
- O aplicativo em si não mudou.

## 0.17 (30/12/2026)

- **Atualizar pelo próprio aplicativo:** uma vez por dia, com internet, o Bastão olha no GitHub se saiu versão nova. Se saiu, aparece o botão **Atualizar** no alto da tela inicial.
- O aplicativo mostra o que mudou, baixa a versão nova, **confere se o arquivo chegou igual ao publicado** (SHA-256) e abre o instalador do Android. Quem confirma a instalação é você, e os dados continuam no celular.
- **••• → Procurar versão nova** olha na hora.
- Se a versão nova muda a troca com o computador, o aplicativo avisa para sincronizar antes e atualizar os dois.
- O app passa a pedir a permissão de instalar aplicativos, só para isso. O Android pergunta na primeira vez.
- Cada versão passa a ser montada, testada e assinada pelo GitHub, com uma **chave só do dono**, que não fica no repositório. A troca da chave é feita sem desinstalar.
- O banco e o arquivo de troca não mudaram: funciona com o mesmo programa do computador da 0.14.

## 0.16 (30/12/2026)

- **Escolher a área do mapa:** **Baixar mapa** mostra um quadro no mapa, com cantos que se arrastam e o tamanho em km. Substitui a lista de 5 a 50 km. Se a área passar do limite, o quadro fica vermelho.
- **••• → Mapa para usar sem internet…** mostra quanto os mapas guardados ocupam, apaga e leva à escolha da área.
- O banco e o arquivo de troca não mudaram: funciona com o mesmo programa do computador da 0.14.

## 0.15 (30/12/2026)

- **Mini mapa** na tela dos pontos, com o fundo do OpenStreetMap, os pontos marcados e onde você está. Um toque abre o mapa grande, com a lista embaixo.
- **Mapa sem internet:** **Baixar mapa** guarda de 5 a 50 km em volta. Dá para parar, continuar e apagar.
- **Sinal do GPS:** barras de sinal e satélites em uso na tela. Em **Detalhes do GPS**, coordenadas, altitude, idade da posição e satélites de cada sistema.
- **Corrigido:** com o celular deitado, os três botões da tela inicial apareciam sem o nome. Agora ficam lado a lado. Em pé, o nome também sumia numa tela pequena depois de trocar dados.
- O app passa a pedir internet, só para o fundo do mapa.
- O banco e o arquivo de troca não mudaram: funciona com o mesmo programa do computador da 0.14.

## 0.14 (29/12/2026)

- **Pontos da fazenda**, terceiro botão ao abrir: um toque marca com o GPS um cocho de água, cocho de ração, cocho de sal, porteira, curral, represa, poço ou cerca. **Outro…** traz mais oito tipos e aceita o que for escrito.
- O app espera a precisão ficar boa (até 10 metros), avisa quando ficou fraca e não marca sem sinal.
- Cada ponto pode ter observação e guarda a fazenda, a hora e a precisão. Funciona sem internet.
- Os pontos vão para o mapa do computador, por Bluetooth ou por arquivo. O que é corrigido ou apagado lá volta para o celular.
- O app passa a pedir a localização exata, só nessa tela.
- O banco do celular passou à versão 7, e o arquivo de troca também. **Só troca com o programa do computador que tem os pontos: atualize os dois juntos.**

## 0.13 (23/12/2026)

- **Dois botões ao abrir:** Estoque de brincos e Manejo com gado. Cada um tem só as suas tarefas, e **Início** volta aos dois.
- **Contagem:** cada leitura mostra qual é o animal e quantos faltam. Dá para trocar um brinco sem sair dela.
- **Animais**, tela nova: diz de quem é o brinco, mostra o rebanho e troca brinco.
- **Registros que o Fertili 360 pede:** parto, monta natural, escore corporal, tônus uterino, ovários, muco, genética, ordenha, cio, aborto, castração, desmame e os dias de gestação.
- Pai, mãe, registros e baixa do animal ficam só no computador.
- O banco do celular não mudou. O arquivo de troca passou à versão 6. **Só troca com o programa do computador que tem os dois botões (PR 6): atualize os dois juntos.**

## 0.12.1 (23/12/2026)

- **Bateria do celular:** com o bastão desligado ou longe e o aplicativo fora da tela, a procura para depois de 10 minutos. Antes, continuava sem fim. Ao voltar ao aplicativo, ele procura de novo na hora.
- Um bastão conectado continua conectado com o celular no bolso, como antes.
- O formato da troca não mudou: funciona com o mesmo programa do computador da 0.12.

## 0.12 (23/12/2026)

- **Listas de manejos:** cada animal que passa recebe a lista toda, como "Compra de gado". São montadas aqui ou no computador e vão de um para o outro.
- **Mudar a lista no meio do trabalho** vale para os próximos animais, e um toque volta para a anterior. Corrigir um animal só continua possível.
- **Trocar brinco** perdido ou estragado em qualquer manejo. O animal continua com o mesmo perfil e histórico.
- **Lote** é mais um manejo da lista: o animal que passa vai para ele.
- **Animal sem chip:** criado pela marca de fogo ou pelo número do brinco, recebe manejo e ganha o chip depois.
- Arquivo de troca na versão 5. **Só troca com o programa do computador que tem as listas (PR 6): atualize os dois juntos.**

## 0.11 (22/12/2026)

- **Celular e computador diferentes?** O celular manda só o que foi mudado e o valor de antes, para o computador perguntar o que manter. A tela amarela avisa quando há escolhas a fazer lá.
- Uma informação escrita no celular não some mais quando chega um arquivo mais novo do computador.
- **Só troca com o programa do computador que tem a tela de escolha: atualize os dois juntos.**

## 0.10.1 (22/12/2026)

Correções da revisão geral. O formato da troca não mudou.

- Um arquivo conferido, mas sem os dados esperados, é recusado. Antes, fechava o aplicativo.
- Um arquivo com mais de 20 MB é recusado antes de encher a memória.
- Um arquivo aberto a partir de outro aplicativo só troca o rebanho depois de você confirmar.
- O estoque, o rebanho e os manejos que vêm do computador entram todos juntos, ou nada entra.
- A lista de uma sessão grande e a planilha ficaram mais rápidas.
- Bastão em modo teclado: uma tecla solta não estraga mais a próxima leitura.

## 0.10 (22/12/2026)

- **Manejo:** IATF em etapas (D0, D8, D10), remédio, vacina, cura, pesagem, diagnóstico de gestação e outros, com as regras do programa do computador.
- **Perfil do animal:** idade, sexo, raça e todos os manejos. Dá para editar no celular.
- Os manejos e os perfis vão para o computador na sincronização e no arquivo, e o histórico de lá vem para o celular.
- Arquivo de troca na versão 4. **Só troca com o programa do computador do PR 6: atualize os dois juntos.**

## 0.9.2 (22/12/2026)

- **A versão do aplicativo** aparece na última linha do **•••**, em todas as abas.

## 0.9.1 (22/12/2026)

- **Correção:** a aba Contagem aparecia cortada em telas estreitas. As cinco abas agora cabem na largura do celular.

## 0.9 (22/12/2026)

- **Sincronizar por Bluetooth**, direto com o computador e nos dois sentidos, sem mandar arquivo. Um código de 4 números confirma que é o computador certo, e nada sai sem tocar em **Permitir**.
- Os dados passam pela mesma verificação do arquivo (SHA-256). Se a conexão cair ou algo se corromper, nada é gravado pela metade.
- A troca por arquivo continua em **•••**.

## 0.8 (22/12/2026)

- **As tarefas do programa do computador:** Entrada, Saída, Conferência e Brincos, com os mesmos nomes, ordem e regras. Elas substituem a tela Leitura e os lotes. Cada lote antigo vira uma Entrada finalizada, sem perder leituras.
- **Contagem do zero:** conta sem ter recebido o rebanho e cadastra a fazenda, o lote e os animais novos.
- **O computador decide:** o celular manda o que foi feito, e o banco do computador aplica as regras dele. O que mudou lá depois da leitura no campo prevalece.
- **O celular recebe também o estoque de brincos** e fica sabendo o que já chegou ao computador.
- **Apagar as leituras guardadas no bastão**, no **•••**, com a quantidade e uma confirmação antes.
- Arquivo de troca na versão 3. Atualize os dois programas juntos.

## 0.7 (22/12/2026)

- **Visual do programa do computador:** a tela inteira muda de cor a cada leitura, com o número gigante, a mesma letra e as mesmas frases.
- **Arquivos conferidos nos dois sentidos** com SHA-256. O arquivo corrompido é recusado, e a tela fica vermelha.
- Só troca arquivos com o Inventário de Brincos na versão do PR 5. Atualize os dois juntos.
- O botão do bastão mostra a bateria e abre as opções de acertar a hora e desconectar.

## 0.6 (22/12/2026)

- **Acertar data e hora do bastão**, no botão **•••**: acerta quando você quiser e mostra a data e a hora que o bastão aceitou. O acerto automático continua.

## 0.5 (22/12/2026)

- **Hora do bastão** acertada pela do celular a cada conexão.
- **Bateria do bastão** na parte de cima da tela.
- **Temperatura do animal** no painel, na lista e no arquivo para o computador, quando o chip mede.

## 0.4 (22/12/2026)

- **Contagem do rebanho** no curral, por fazenda ou lote, com as regras do programa do computador: quem passou, quem falta e quem é de outro lugar.
- **Rebanho no celular:** recebe do computador as fazendas e os animais. Cada chip lido mostra brinco, categoria, fazenda e lote.
- **Procurar animal** por brinco, marca de fogo ou chip.
- **Enviar ao computador** passa a levar também as contagens, num arquivo JSON. A planilha ficou em **•••**.
- **Correção:** na 0.3, o tipo do arquivo impedia o Bluetooth de aparecer na lista de envio.

## 0.3 (22/12/2026)

- **Conferência do código de verificação** de cada leitura. Se o código não confere, a leitura é recusada e nada é gravado.
- **Informações extras** por chip: número visual, descrição, local ou pasto e observação.
- O banco passa a guardar o tipo do chip e a linha original do bastão, com o código. As leituras da 0.2 são mantidas.
- **Enviar ao computador:** gera um arquivo com tudo, para importar no Inventário de Brincos. O arquivo sai pela lista de compartilhar do Android, que inclui o Bluetooth.
- Tela nova: um painel grande muda de cor a cada leitura (verde, amarelo ou vermelho), e o que se usa pouco foi para o botão **•••**.

## 0.2 (22/12/2026)

- Bluetooth LE, para o bastão `RFID_UART`, sem pareamento.
- Busca do bastão dentro do app.
- País com 4 dígitos (`0982 000123456789`).

## 0.1 (22/12/2026)

- Bluetooth clássico (SPP), lotes, planilha CSV e envio da lista.
