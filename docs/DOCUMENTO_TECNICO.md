# Leitura e transferência de identificação eletrônica bovina com bastão RFID e celular

Documento técnico do aplicativo Bastão. Versão 0.16, 30 de dezembro de 2026.

## Resumo

O aplicativo transforma um celular Android em coletor de campo para um bastão leitor de chips bovinos. Cada leitura chega por Bluetooth LE com um código de verificação. O aplicativo recalcula esse código, recusa a leitura que não confere e grava as demais num banco local. O aplicativo tem as tarefas do programa do computador: entrada, saída e conferência de brincos, consulta e contagem do rebanho. Também marca, com o GPS do celular, os pontos da fazenda. O estoque e o rebanho vão do computador para o celular num arquivo, mas não são obrigatórios: dá para começar do zero no campo. O que foi feito volta noutro arquivo, que pode ser importado várias vezes sem duplicar dados. O banco do computador é o principal, e é ele que decide o que cada leitura muda. Cada etapa da troca é conferida: a leitura por um CRC-16, os comandos do bastão por uma soma e os arquivos por um SHA-256.

## 1. Problema

O número de um chip tem 15 dígitos. Copiado à mão, ou recebido com um dígito trocado, ele aponta para outro animal, ou para nenhum. No curral também não há computador por perto, e muitas vezes não há internet.

O aplicativo precisa, portanto:

1. receber o número direto do bastão;
2. provar que ele chegou como o bastão mandou;
3. guardar tudo sem depender de internet;
4. dizer, na hora, de que animal é o chip e quem ainda falta contar;
5. entregar os dados ao Inventário de Brincos, que é onde fica o cadastro definitivo.

## 2. Visão geral

```
 chip ──134,2 kHz──▶ bastão ──Bluetooth LE──▶ aplicativo ◀──estoque, rebanho── Inventário de Brincos
                                               │  │  ──sessões e──▶
                                               │  │    contagens
                                               │  confere
                                               │  o código
                                               ▼
                                          banco SQLite
```

| Arquivo em `app/src/main/java/br/com/bastao/` | Função |
|---|---|
| `ReaderSearch.kt` | Procura os bastões por perto |
| `BleConnection.kt` | Conexão Bluetooth LE |
| `ReaderConnection.kt` | Conexão Bluetooth clássica (SPP) |
| `SearchLimit.kt` | Quando parar de procurar o bastão com o aplicativo fora da tela |
| `LineFramer.kt` | Junta os pedaços recebidos em linhas inteiras |
| `ReaderCommands.kt` | Comandos de hora, bateria e memória, e separação das respostas do bastão |
| `VerificationCode.kt` | Calcula e confere o código de verificação |
| `TagParser.kt` | Extrai o número do chip da linha |
| `Database.kt` | Banco SQLite: criação e atualização |
| `Stock.kt` | Tarefas, situações de um brinco e regras do estoque |
| `StockStore.kt` | Brincos, sessões e leituras, no banco |
| `HerdStore.kt` | Rebanho e contagens, no banco |
| `Herd.kt` | Animal e fazenda |
| `Handling.kt`, `HandlingStore.kt` | Manejos e IATF: regras e banco |
| `Profile.kt` | Perfil do animal: categoria, sexo, nascimento e idade |
| `Sale.kt`, `SaleStore.kt` | Venda: preço, conta e banco |
| `Scale.kt` | O que a balança manda, quando um peso vale e o registro dela |
| `ScaleLearner.kt` | Descobre o formato da balança pelos pesos digitados, e quando um peso parou de mudar |
| `DeviceDialog.kt`, `Signal.kt` | O cartão do bastão e o da balança, e o sinal em três degraus |
| `ScaleConnection.kt`, `ScaleDesk.kt` | Conexão com a balança, separada da do bastão |
| `FieldPoint.kt` | Pontos da fazenda: tipos, quando uma posição do GPS serve, e banco |
| `Gps.kt` | O GPS do celular, ligado só com a tela dos pontos à vista |
| `FarmMap.kt` | O mapa: fundo, pontos, posição, escala e toques |
| `MapTiles.kt` | Baixa e guarda os quadrados do mapa |
| `VectorTile.kt`, `MapDrawing.kt` | Leem um quadrado do mapa e o desenham |
| `ComputerFile.kt` | Lê o arquivo que vem do computador |
| `Counting.kt` | Regras da contagem |
| `ComputerSync.kt` | Conversa com o computador por Bluetooth: passos, pedaços e recusas |
| `ComputerLink.kt` | O celular como servidor Bluetooth LE |
| `Envelope.kt` | Verificação dos arquivos trocados com o computador |
| `TransferFile.kt` | Gera o arquivo para o computador |
| `Palette.kt`, `Label.kt`, `CardAdapter.kt` | Cores, forma de mostrar um brinco e cartões das leituras |
| `BastaoApp.kt` | Estado que sobrevive à rotação da tela: conexão, tarefa, lote e local, última leitura |
| `ReaderActivity.kt` | O que as telas têm em comum: bastão, painel, arquivos |
| `MainActivity.kt` | Tela inicial, com os três modos |
| `StockActivity.kt` | Telas Entrada, Saída, Conferência e Brincos |
| `AnimalsActivity.kt` | Tela Animais: consulta e troca de brinco |
| `CountActivity.kt` | Tela Contagem |
| `PointsActivity.kt` | Tela Pontos |
| `SaleActivity.kt` | Tela Vender |
| `HandlingActivity.kt`, `Form.kt` | Tela Manejo e as janelas com campos |

Fora o próprio Android, a única biblioteca é a `androidx.core`, usada para entregar o arquivo a outros aplicativos com segurança.

## 3. O bastão

| Item | Valor |
|---|---|
| Marca e modelo | PecFort CT, azul e branco |
| Identificação na tela | "LF RFID Reader", versão 4.55 |
| Nome no Bluetooth | `RFID_UART` (módulo MUYU MY-BT102) |
| Modos | BLE, SPP e HID; o recomendado é o BLE |
| Serviço e característica (BLE) | FFE0 e FFE1, por notificação, sem pareamento |
| Chips | ISO 11784/11785, FDX-B e HDX, 134,2 kHz |

A marca foi informada pelo dono do bastão. É provável, mas não confirmado, que o fabricante seja a Cronos-Tech e o modelo, o CT-002: o [manual do CT-002](https://manuals.plus/cronos-tech/ct-002-low-frequency-microchips-stick-reader-manual) descreve um bastão com nome Bluetooth quase igual, e a [lista de leitores do Fertili](https://fertili.com.br/docs/leitor-de-brinco) traz "PecFort: CT, CT002". Falta conferir a etiqueta.

Cada leitura é uma linha de texto:

```
UFDXB    901 025000195597*BBC5\r
 └─┬┘    └┬┘ └────┬─────┘ └┬─┘
 tipo   país ou   número   código de
        fabric.   do animal verificação
```

O Bluetooth LE pode partir a linha em pedaços, e por isso o aplicativo só a processa no fim (`\r`). Se o fim não chegar em 0,4 segundo, a linha é aceita só se já estiver completa. Uma linha do `RFID_UART` sem o código nunca é considerada completa.

Um chip que mede temperatura manda o valor depois do número: `UFDXB    900 000000000001 38.5*CCCC` (número fictício). O código de verificação cobre a temperatura também. Ela é mostrada em °C na leitura e não ocupa coluna no banco, porque já está na linha original. Um chip entra uma vez por sessão: numa releitura, o painel mostra a temperatura nova, mas a gravada continua sendo a primeira. Ainda não se sabe com que precisão o chip mede, e por isso o valor não deve ser usado como diagnóstico.

O bastão pode mandar uma linha `ERROR` depois de uma leitura boa. Ela é ignorada.

Também são aceitos bastões de Bluetooth clássico, bastões em modo teclado e os formatos `985 155000012939`, `985155000012939`, `0982 000123456789`, `1000000985155000012939` e `8000F66416B8808B` (hexadecimal).

### Comandos enviados ao bastão

Ao conectar no `RFID_UART` por Bluetooth LE, o aplicativo manda dois comandos pela característica FFE1: hora e bateria. Os outros só saem quando alguém pede. A bateria é perguntada de novo a cada 5 minutos.

| Função | Pedido | Resposta |
|---|---|---|
| Acertar a hora | `0A FF 08 20 AA MM DD hh mm ss CONF` | `0B 00 02 00 F3` |
| Ler a bateria | `0A FF 02 25 D0` | `0B 00 03 00 PP CONF`, com a porcentagem em `PP` |
| Contar as guardadas | `0A FF 02 40 B5` | `0B 00 06 00 NN NN NN NN CONF`, com a quantidade em `NN` |
| Apagar as guardadas | `0A FF 02 42 B3` | a resposta nunca foi vista; ver abaixo |

- `CONF` é o complemento de dois da soma dos bytes anteriores. A hora é a do celular, com ano de dois dígitos.
- A resposta não diz a que pedido pertence. Por isso vai um comando por vez, com espera de até 2 segundos, e o tamanho da resposta é conferido.
- As respostas são binárias e chegam pelo mesmo caminho das leituras. Elas são separadas antes da montagem das linhas, porque uma bateria em 13% é o byte `0D`, igual ao fim de linha.
- O acerto automático é silencioso; se o bastão não aceitar, o aplicativo avisa uma vez e continua lendo.
- **Bastão → Acertar data e hora** repete o acerto e mostra a data e a hora que o bastão aceitou. É sempre a hora do celular: uma hora escolhida à mão seria trocada na conexão seguinte.
- Outros bastões e a conexão SPP não recebem nenhum comando.

**Reconexão.** Se o bastão some, o aplicativo tenta de novo sem parar enquanto alguma tela dele estiver aberta. Por Bluetooth LE, cada tentativa leva cerca de 30 segundos. Fora da tela, desiste depois de 10 minutos seguidos sem conexão (`SearchLimit.kt`): é tempo para o bastão cair e voltar com o celular no bolso, sem gastar bateria a noite toda. Ao voltar ao aplicativo, a procura recomeça na hora. O prazo usa o relógio que não para com o celular dormindo e é conferido a cada tentativa. Quem tocou em desconectar continua desconectado.

Os comandos foram descobertos e confirmados numa gravação do bastão real, descrita em [DATA_E_HORA_DO_BASTAO.md](https://github.com/TheKing1248/inventario-brincos/blob/main/docs/DATA_E_HORA_DO_BASTAO.md). **O aplicativo não tem, e não deve ter, o comando `23`, que grava ajustes de função desconhecida.** Um teste garante que só existem os quatro da tabela.

#### Apagar as leituras guardadas

O comando `42` não tem volta, e por isso só sai depois de um toque e de uma confirmação:

1. **Bastão → Apagar as leituras do bastão…** conta as guardadas (`40`). Sem resposta, nada é apagado.
2. O aviso mostra a quantidade e diz que não dá para desfazer.
3. Depois da confirmação, conta de novo. Se o número mudou, pergunta outra vez.
4. Manda o `42` uma vez só, com espera de até 10 segundos. Ele nunca é repetido sozinho.
5. Conta de novo e mostra o que aconteceu: apagadas, quantas restam, ou sem confirmação do bastão.

O passo 5 existe porque a resposta do bastão ao `42` é desconhecida: o resultado vem da contagem, e não dela. O fluxo só foi testado com um bastão simulado. O programa do computador segue os mesmos passos.

## 4. Código de verificação

### Como é calculado

O código é um CRC-16 da linha, do primeiro caractere até o `*`, inclusive:

| Parâmetro | Valor |
|---|---|
| Polinômio | `0x1021` |
| Valor inicial | `0x1D0F` |
| Resultado | 4 algarismos hexadecimais |

Exemplo: o CRC-16 de `UFDXB    901 025000195597*` é `BBC5`.

O fabricante não publica essa fórmula. Ela foi descoberta no projeto do programa do computador, comparando três brincos, e os dois programas fazem a mesma conta.

### Regra

| Linha | Decisão |
|---|---|
| Tem código e ele confere | Grava |
| Tem código e ele não confere | Recusa |
| Começa com `UFDX` ou `UHDX` e veio sem código | Recusa: chegou cortada |
| É de outro bastão, que não manda código | Grava, e a ficha informa que não houve verificação |
| Número digitado | Grava, e a ficha informa que foi digitado |

### O que ele garante, e o que não garante

O código detecta erro **no caminho entre o bastão e o celular**. Um CRC-16 pega qualquer erro concentrado em até 16 bits seguidos, o que inclui qualquer dígito trocado. Erros maiores e aleatórios passam em cerca de 1 em 65.536 casos.

Ele não prova que o chip é autêntico, nem que está no animal certo. Também não é o CRC gravado dentro do chip pela norma ISO: esse é conferido, ou não, pelo próprio bastão, que não informa o resultado.

## 5. Banco de dados

SQLite, no arquivo `leituras.db`, dentro da área privada do aplicativo.

| Tabela | Colunas |
|---|---|
| `stock_tag` (brinco) | `tag`, `visual_number`, `description`, `lot`, `place`, `note`, `status`, `updated_at` |
| `session` (sessão) | `id`, `mode`, `name`, `started_at`, `finished_at`, `sent`, `received` |
| `session_reading` (leitura) | `id`, `session_id`, `tag`, `read_at`, `result`, `new_status`, `lot`, `place`, `reason`, `chip_type`, `raw_line` |
| `tag_info` (informações extras) | `number`, `visual_number`, `description`, `place`, `note`, `updated_at` |
| `farm` (fazenda) | `id`, `name` |
| `animal` | `id`, `chip`, `visual`, `brand`, `name`, `category`, `farm_id`, `lot`, `paddock`, `status`, `sex`, `breed`, `birth`, `updated_at` |
| `profile_edit` (o que mudou no perfil) | `animal_id`, `category`, `sex`, `birth`, `breed`, `brand`, `changed_at` |
| `handling` (manejo) | `id`, `key`, `type`, `name`, `product`, `dose`, `reason`, `semen`, `inseminator`, `note`, `iatf_key`, `iatf_name`, `iatf_days`, `iatf_d0`, `day`, `farm_id`, `farm_name`, `category`, `date`, `started_at`, `finished_at`, `sent`, `received`, `job`, `in_list` |
| `handling_item` (animal do manejo) | `id`, `handling_id`, `animal_id`, `chip`, `visual`, `brand`, `value`, `done_at`, `raw_line`, `before` |
| `job_list` | as listas já usadas no trabalho aberto |
| `saved_list` (lista guardada) | `key`, `name`, `items`, `from_computer`, `deleted` |
| `iatf`, `iatf_done` | IATFs em andamento, e quem o computador diz que passou em cada etapa |
| `animal_history`, `suggestion` | os últimos manejos de cada animal e o que já foi escrito em cada campo, vindos do computador |
| `point` (ponto da fazenda) | `key`, `type`, `note`, `farm`, `farm_new`, `latitude`, `longitude`, `accuracy`, `taken_at`, `sent`, `from_computer` |
| `sale` (venda) | `id`, `key`, `farm_id`, `farm_name`, `buyer`, `price`, `date`, `document`, `note`, `started_at`, `finished_at`, `sent`, `received` |
| `sale_item` (animal da venda) | `id`, `sale_id`, `animal_id`, `chip`, `visual`, `brand`, `kg`, `from_scale`, `passed_at`, `raw_line` |
| `weighing` (pesagem sem número) | `id`, `key`, `name`, `started_at`, `finished_at`, `sent`, `received` |
| `weighing_item` | `id`, `weighing_id`, `kg`, `from_scale`, `weighed_at` |
| `counting` (contagem) | `id`, `name`, `farm_id`, `farm_name`, `lot`, `responsible`, `started_at`, `finished_at`, `registers`, `received` |
| `count_item` (item da contagem) | `id`, `counting_id`, `animal_id`, `chip`, `visual`, `brand`, `label`, `read_at`, `result`, `detail`, `raw_line` |

- Um brinco entra **uma vez por sessão**, por regra do próprio banco (`UNIQUE(session_id, tag)`).
- `stock_tag` é a cópia do que está no computador. O que foi feito no celular não a altera: fica nas leituras (`new_status`) e é somado na hora de mostrar. Assim, apagar uma leitura desfaz o efeito dela.
- Uma sessão enviada (`sent`) não pode ser continuada. O que vier depois é outra sessão, e o computador reconhece cada uma pelo modo e pelo início.
- `received` só é marcado quando o arquivo do computador diz que a sessão chegou.
- As informações extras pertencem ao brinco, e não à leitura.
- `raw_line` guarda a linha original com o código, e por isso a conferência pode ser refeita a qualquer momento, inclusive no computador.
- Uma leitura recusada não entra no banco. As últimas 100 linhas recebidas, boas ou não, ficam na memória até o aplicativo fechar, em **Bastão → Dados recebidos do bastão**.
- `farm` e `animal` são uma cópia do computador, trocada a cada recebimento. Fazendas e animais criados no campo têm número negativo e continuam no celular até o computador confirmar que chegaram.
- `count_item` guarda a identificação do animal, e não só o número interno. Assim, um rebanho novo não muda contagens antigas.
- O que foi feito aqui num manejo soma ao que veio do computador até ele confirmar, pela `key`, que recebeu. O animal criado no celular passa então a ter o número de lá.
- Uma edição de brinco (`tag_info`) ou de perfil (`profile_edit`) fica guardada até o computador devolver a chave dela.
- Apagar uma sessão ou uma leitura não apaga as informações extras do chip.

## 6. Tarefas

### Os três modos

A tela inicial separa **Estoque de brincos** (Entrada, Saída, Conferência e Brincos) de **Manejo com gado** (Contagem, Manejo e Animais) e de **Pontos da fazenda**. As abas mostram só as tarefas do modo aberto.

- Cada botão volta à última tarefa daquele modo. No do gado, uma contagem ou um manejo em andamento tem preferência.
- Uma leitura na tela inicial ou em Animais é só consulta: nada é gravado.
- A troca de brinco fora de um manejo grava um trabalho próprio, já finalizado, e não mexe na contagem aberta. **Desfazer** o apaga.

### Estoque de brincos

As regras são as de `inventario/estoque.py`, no programa do computador. Quem decide é ele: o resultado no celular é uma previsão, feita com o que o celular conhece.

| Situação do brinco | Entrada | Saída | Conferência |
|---|---|---|---|
| Não cadastrado | Entra no estoque | Não cadastrado | Não cadastrado |
| Em estoque | Já estava | Sai, com o motivo | Está no estoque |
| Fora do estoque | Volta ao estoque | Já estava fora | Consta fora do estoque |
| Num animal | Nada muda | Nada muda | Consta fora do estoque |

Enquanto o celular não recebeu o estoque, um brinco desconhecido na Saída ou na Conferência aparece como "Anotado": o celular não tem como saber se ele está cadastrado, e o computador resolve na importação.

### Contagem do rebanho

As regras são as mesmas de `inventario/contagem.py`, no programa do computador. **Esperados** são os animais com situação "rebanho" na fazenda e, se escolhido, no lote. O nome do lote não diferencia maiúsculas.

| Resultado | Quando | Cor |
|---|---|---|
| `contado` | O animal é esperado ali | Verde |
| `outro_lote` / `outra_fazenda` | O animal consta em outro lugar; o lugar aparece no painel | Amarelo |
| `sem_animal` | O chip não está em nenhum animal, e a contagem não cadastra novos | Vermelho |
| `faltando` | Gravado ao finalizar, para cada esperado que não passou | |

- **Contagem que cadastra:** com "Cadastrar animais novos", o chip, brinco ou marca de fogo desconhecido vira um animal do lugar contado. Fazenda e lote também podem ser criados ali. É assim que se começa do zero no campo.
- Um animal conta uma vez só. A segunda leitura avisa "Já foi contado".
- Animal vendido, morto ou desaparecido não é contado, e o painel mostra a situação dele.
- O animal sem chip é contado pelo brinco numerado ou pela marca de fogo. Se o número existir em mais de um animal, o aplicativo pergunta qual é.
- Só há uma contagem aberta por vez, e ela continua aberta se o aplicativo fechar. Não é possível receber outro rebanho enquanto ela estiver aberta, porque a lista de quem falta mudaria no meio.
- Finalizar grava a lista de quem faltou, que não muda mais.

### Manejo

As regras são as de `inventario/manejo.py`, e o computador as confere de novo na importação.

- Cada animal passa uma vez por manejo e, na IATF, uma vez por etapa. Quem não passou no D0 é gravado com aviso em amarelo.
- IATF e diagnóstico recusam macho. Animal vendido, morto ou desaparecido é recusado em todos.
- O que se pergunta de cada animal fica em `value`. Com mais de uma parte, elas são separadas por ` / `, e `-` marca a parte vazia no meio. As regras de cada tipo estão em `HandlingRules.VALUES`. Sem a resposta obrigatória, nada é gravado.
- O peso vai de 10 a 1500 kg, o escore e o tônus de 1 a 5, a ordenha de 0 a 80 kg e a gestação de 1 a 300 dias.
- Cio, aborto, castração e desmame são do tipo `outro`, com o nome já escrito.
- A IATF sai da lista quando todos os do D0 passam na última etapa.
- Um **trabalho** é um ou mais manejos abertos juntos, com o mesmo `job`. `in_list` diz quais o próximo animal recebe: mudar a lista não mexe em quem já passou.
- Só há um trabalho aberto por vez, e ele continua aberto se o aplicativo fechar. É preciso finalizá-lo para receber do computador. O enviado não pode ser continuado.
- Se um manejo da lista não serve ao animal, como IATF num macho, os outros são gravados, e o aviso diz qual ficou de fora.
- Uma lista guardada nunca muda: alterar é apagar e criar outra. Assim, não há conflito com o computador. A apagada fica marcada até ele confirmar.
- **Lote** (`lugar`) e **troca de brinco** (`troca`) também são manejos. `before` guarda o lote ou o brinco de antes, para desfazer, e para o computador saber se o animal mudou lá nesse meio-tempo. Se mudou, vale o do computador, e ele avisa.
- Desfazer um lote só devolve o animal ao anterior se aquele foi o último. Se ele recebeu outro depois, fica no mais novo.
- Um brinco que já está em outro animal é recusado na troca.
- O perfil segue as regras do computador: a categoria diz o sexo, a idade vira nascimento, campo vazio não apaga e a marca de fogo só entra em quem não tem.

### Venda

As regras são as de `inventario/venda.py` e `inventario/preco.py`, descritas em [VENDA.md](https://github.com/TheKing1248/inventario-brincos/blob/main/docs/VENDA.md), e o computador refaz a conta na importação.

- O animal entra na venda na leitura, mesmo sem peso, uma vez só (`UNIQUE(sale_id, animal_id)`). Quem consta como vendido, morto ou desaparecido é recusado.
- Por arroba: peso × rendimento ÷ 15 × preço. O valor é arredondado ao centavo em cada animal, e o total é a soma deles. Os dois programas dão o mesmo centavo.
- Só há uma venda aberta por vez, e ela continua aberta se o aplicativo fechar. A baixa é do computador.

### Balança

- **Conexão:** Bluetooth LE, separada da do bastão. Liga nas telas que pesam. Ligada pelo botão **Balança**, no alto de todas as telas, continua ligada até sair do aplicativo ou desconectar. O aplicativo **só escuta**: assina os avisos, lê o que é legível e não manda comando nenhum.
- **Formato:** `[402.5]` é peso firme e `[U402.5]` é ainda balançando. É o que a S3 responde **pelo cabo**, segundo código aberto testado por outros. **O que ela manda por Bluetooth não foi visto.** Outro formato não vira peso sozinho, porque um palpite errado entraria calado na venda: a tela pede para digitar, e o aplicativo aprende.
- **Aprender** (`ScaleLearner`): cada peso digitado é comparado com a última mensagem de cada canal. Uma regra (canal, jeito de escrever, posição, divisor) só é proposta se explica três pesos a 5 kg ou mais um do outro e dois terços das amostras, com até 0,5 kg de diferença. Guardam-se todas as que empatam; onde elas discordam, não há peso. Só vale depois do sim da pessoa, para aquela balança (`regra <endereço>` nas preferências), e o texto guardado é igual ao do computador. O formato aprendido não diz se o peso está firme: firme é não mudar mais que 1 kg por 2 segundos.
- **Bateria e sinal:** a bateria vem da característica padrão `2A19`, se a balança a tiver (a S3 respondeu 0 estando ligada, e por isso 0 vale como "não informa"), e nunca entra na procura do formato. O sinal (`readRemoteRssi`) é medido a cada 2 segundos, só com o cartão aberto. Nada é escrito no aparelho. Limites: forte até -67 dBm, bom até -80, com 3 de folga para não ficar pulando; são os mesmos do computador.
- **Primeiro peso:** a balança nunca conferida sempre pergunta, mesmo com a confirmação desligada, porque pode estar em outra unidade.
- **Registro** (`ScaleLog`): serviços, mensagens em hexadecimal e os pesos digitados na mesma hora, que servem para comparar. Fica em `balanca.txt`, na área privada, e só sai se a pessoa compartilhar.
- **Um peso, um animal** (`Platform`): são precisos dois pesos firmes seguidos, de 20 kg ou mais, com até 2 kg de diferença. Depois de usado, o próximo só vale quando a balança cair abaixo de 20 kg. Um peso digitado também ocupa quem está em cima.
- **Pedir confirmação** (`confirmEntries`): com ela ligada, nada é gravado na venda nem no manejo antes de **Gravar**. Uma leitura ruim no meio não fecha a pergunta.

### Só pesar

- `Weighing.kt` tem as regras e `WeighingActivity` a tela, no modo `ONLY_WEIGHING`. O número do animal é a ordem do peso na pesagem.
- Usa a mesma regra da balança: um peso por animal, e o primeiro peso de uma balança nova é conferido. Nenhum animal é criado, e um brinco lido só gera um aviso.
- Só há uma pesagem aberta por vez, e ela continua aberta se o aplicativo fechar.

### Pontos da fazenda

Um toque no tipo pede uma posição ao GPS do aparelho, sem internet e sem os serviços do Google. A posição traz a própria estimativa de erro, em metros, e é ela que decide (`FixRules`):

| Melhor posição desde o toque | O que acontece |
|---|---|
| Erro de até 10 m | Marca na hora |
| Pior que 10 m | Espera melhorar, com **Cancelar** na tela |
| Até 50 m, depois de 15 s | Marca, em amarelo, "pouco preciso" |
| Pior que 50 m, ou nenhuma, depois de 120 s | Não marca nada, em vermelho |

- Uma posição de mais de 3 segundos antes do toque não serve: quem marca vinha andando.
- Outro toque no mesmo tipo em menos de 3 segundos depois de marcar é ignorado.
- Sair da tela cancela a espera e desliga o GPS, que gasta bateria.
- As coordenadas são WGS 84, com 7 casas, e vão junto com a precisão e a hora.
- O bastão não grava nada nesta tela.
- Os oito tipos com botão, as cores e os outros tipos são iguais aos de `inventario/pontos.py`.
- Um ponto só muda aqui enquanto não foi enviado. Depois, só no computador: assim não há divergência para resolver.

**Sinal:** a força é a média, em dB-Hz, dos quatro satélites mais fortes em uso. A partir de 35 é forte, a partir de 25 é médio, abaixo disso é fraco. Os cortes são nossos. O Android 6 não informa os satélites, e a linha não aparece.

### Mapa

O fundo vem do [OpenFreeMap](https://openfreemap.org), feito com os dados do OpenStreetMap, em quadrados vetoriais (Mapbox Vector Tile, níveis 6 a 14). O servidor do próprio OpenStreetMap [proíbe baixar para usar sem internet](https://operations.osmfoundation.org/policies/tiles/). O OpenFreeMap [permite](https://openfreemap.org/tos/), com condições que o código cumpre: por download, até 3.000 quadrados, 50 MB e 4 pedidos ao mesmo tempo, começado pela pessoa e com o nome do aplicativo no pedido.

| O que | Onde fica | Até quando |
|---|---|---|
| Baixado de propósito | `no_backup/mapa` | até a pessoa apagar |
| Só visto | `cache/mapa` | até passar de 30 MB; depois de 30 dias é baixado de novo, se houver internet |

- O leitor e o desenho são do próprio aplicativo, sem biblioteca nova. Um arquivo cortado ou trocado é ignorado, e aparece o quadrado do nível de cima, ampliado.
- Depois de uma falha de internet, o aplicativo espera 30 segundos antes de tentar de novo.
- A área é escolhida num quadro sobre o mapa (`FarmMap.choose`). `MapArea` a mede e conta os quadrados dos níveis 6 a 14 antes de montar a lista; acima de 3.000 não baixa. O limite de 50 MB só se conhece durante o download, que então para e guarda o que já veio.
- Os mapas ficam fora do backup do Android, porque passariam do limite dele.
- A identificação de quem fez o mapa fica sempre à vista: a licença exige.

## 7. Troca de dados com o computador

### Dois caminhos, os mesmos dados

- **Bluetooth direto:** com o celular perto do computador, um sincronismo só manda e recebe. É o mais prático.
- **Arquivo:** vai por WhatsApp, e-mail ou Drive, com os dois longe um do outro, e serve de cópia de segurança.

O que passa é o mesmo arquivo, com a mesma verificação e as mesmas regras.

### Verificação

Os dois arquivos têm o mesmo envelope, em JSON e UTF-8. O conteúdo vai dentro dele, como texto:

```json
{"formato": "rebanho-para-o-celular", "versao": 7, "sha256": "…", "conteudo": "{\"fazendas\": …}"}
```

`sha256` é o SHA-256 de `formato`, `versao` e `conteudo`, separados por quebra de linha. Quem recebe confere o formato, a versão e a conta, nesta ordem, antes de ler o conteúdo.

- **Por que SHA-256, e não um dígito verificador:** ele confere o arquivo inteiro de uma vez, e na prática nenhum erro passa. Já vem pronto no Android e no Python.
- **Por que o conteúdo é texto:** a conta não depende de espaços, acentos escapados ou ordem dos campos.
- **O que ele não faz:** não impede falsificação. Quem alterar o arquivo de propósito pode refazer a conta.
- O vetor de teste é o mesmo nos dois programas: formato `teste`, versão 2 e conteúdo `{"nome":"São João"}` dão `0eda766d4c5dc8d2ce0b37d520dc82d2820b419c65c1559107637ba0842a7fff`.
- Mudou o formato? A `versao` aumenta, e os dois programas são atualizados juntos. Um arquivo de versão diferente é recusado, com o aviso de qual lado atualizar.

| Trecho | Verificação |
|---|---|
| Bastão → celular, leituras | CRC-16 do bastão, em cada linha |
| Celular ↔ bastão, hora e bateria | Soma de verificação de cada mensagem |
| Celular ↔ computador, arquivos | SHA-256 do arquivo, e de novo o CRC-16 de cada leitura |

### Do computador para o celular

Formato `rebanho-para-o-celular`, gerado na tela **Celular**. O conteúdo:

```json
{"gerado_em": "2026-12-22 10:00:00",
 "fazendas": [{"id": 1, "nome": "Boa Vista"}],
 "animais": [{"id": 7, "chip": "901025000195597", "visual": "V-AMARELO-0123", "marca_fogo": "", "nome": "",
              "sexo": "F", "categoria": "Vaca", "raca": "", "fazenda_id": 1, "lote": "A", "pasto": "",
              "situacao": "rebanho"}],
 "brincos": [{"tag": "901025000195597", "numero_visual": "", "descricao": "", "lote": "Compra 1", "local": "Curral",
              "observacao": "", "status": "ativo", "atualizado_em": "2026-12-22 08:00:00"}],
 "sessoes_recebidas": [{"modo": "entrada", "inicio": "2026-12-22 07:50:00"}],
 "contagens_recebidas": [{"nome": "Balanço 2026", "inicio": "2026-12-22 07:50:00"}]}
```

Desde a versão 4 vão também `iatfs`, `manejos_do_animal`, `manejos_recebidos` e `sugestoes`; na volta, `iatfs`, `manejos` e `perfis`. A ida leva ainda `edicoes_recebidas` e `divergencias` (ver "Quando os dois lados mudaram"). A versão 5 acrescenta `conjuntos` (as listas) nos dois sentidos, `conjuntos_apagados` na ida e, em cada manejo da volta, `lote`, que junta os do mesmo trabalho. A versão 6 acrescenta tipos de manejo, sem mudar os campos. A versão 7 acrescenta `pontos` nos dois sentidos e `pontos_apagados` na ida. Os campos estão em [Integração com o celular](https://github.com/TheKing1248/inventario-brincos/blob/main/docs/INTEGRACAO_COM_O_CELULAR.md), no repositório do programa do computador.

`sessoes_recebidas` e `contagens_recebidas` dizem ao celular o que já chegou. Só então ele deixa de somar aquelas leituras à cópia do estoque.

Vão os animais de todas as situações, para o aplicativo avisar quando passa um que consta como vendido. Se o arquivo for recusado, tudo fica como estava.

### Do celular para o computador

Formato `celular-para-o-computador`, com as sessões finalizadas, as informações extras editadas e as contagens finalizadas. O conteúdo:

```json
{"gerado_em": "2026-12-22 18:12:52",
 "sessoes": [{"modo": "entrada", "nome": "", "inicio": "2026-12-22 07:50:00", "fim": "2026-12-22 08:10:00",
              "leituras": [{"tag": "901025000195597", "lido_em": "2026-12-22 08:00:00", "lote": "Compra 1",
                            "local": "Curral", "tipo_chip": "FDXB",
                            "linha_do_bastao": "UFDXB    901 025000195597*BBC5"}]}],
 "cadastros": [{"tag": "901025000195597", "numero_visual": "0123", "chave": "4669f88b17a34f3fb3ca5547aa393eb4",
                "antes": {"numero_visual": ""}, "alterado_em": "2026-12-22 08:03:10"}],
 "contagens": [{"nome": "Balanço 2026", "fazenda": "Boa Vista", "lote": "A", "responsavel": "Ana",
                "inicio": "2026-12-22 07:50:00", "fim": "2026-12-22 09:00:00", "fazenda_nova": false,
                "itens": [{"animal": 7, "chip": "901025000195597", "visual": "V-AMARELO-0123", "marca_fogo": "",
                           "lido_em": "2026-12-22 08:00:00", "resultado": "contado", "detalhe": "",
                           "linha_do_bastao": "UFDXB    901 025000195597*BBC5"}]}]}
```

- `vendas` é opcional e não mudou a versão do formato. Só vão as finalizadas, e o computador responde com as chaves em `vendas_recebidas`. Um computador sem a venda ignora o campo, e ela continua como não recebida no celular. Os campos estão em [Integração com o celular](https://github.com/TheKing1248/inventario-brincos/blob/main/docs/INTEGRACAO_COM_O_CELULAR.md).
- `manejos_feitos`, na ida, também é opcional: os manejos finalizados no computador, para o Histórico. `ComputerFile` os lê em `ComputerHandling`, e `HandlingStore.replace` troca a cópia inteira (tabelas `computer_handling` e `computer_handling_item`, banco na versão 9). O Histórico (`Past.kt`) junta essa cópia com o que foi feito no celular e o computador ainda não recebeu; as regras de "quem faltou", do dia falado ("Hoje", "Seg 28/12") e do ganho de peso estão em `PastRules` e são as mesmas de `inventario/historico.py`, no programa do computador.
- `pesagens`, na volta, é opcional: as pesagens sem número finalizadas, com `chave`, `nome`, `inicio`, `fim` e `pesos` (`kg`, `pesado_em`, `da_balanca`). O computador responde com as chaves em `pesagens_recebidas`, e só então a pesagem consta como enviada (banco na versão 10).
- As telas de consulta (Histórico, dia de curral, ficha do animal) são uma pilha (`Sheet.kt`) sobre a tarefa, dentro da mesma tela: `ReaderActivity.refresh()` desenha a de cima ou, sem nenhuma, a tarefa (`refreshTask()`). Voltar desce uma, e a pilha sobrevive quando o Android recria a tela.
- `temperatura`, em °C, aparece na leitura quando o chip mede. O valor também está em `linha_do_bastao`.
- Um campo sem dado não aparece.
- `modo` é `entrada`, `saida` ou `conferencia`. Na saída, `motivo` diz por que o brinco saiu.
- `fazenda_nova` diz que a fazenda foi criada no campo. Um animal criado no campo tem `"novo": true` no lugar de `animal`.
- As datas estão no fuso do celular. `alterado_em` é a data em que as informações extras foram editadas.
- `linha_do_bastao` fica vazia quando o número foi digitado ou o animal foi contado na mão.
- O arquivo é compartilhado com o tipo `text/plain`, porque o Bluetooth do Android só aceita uma lista fixa de tipos, que não inclui JSON nem CSV.

**••• → Enviar planilha** gera um CSV para o Excel, só com as leituras: separado por `;`, com BOM e com um apóstrofo antes de textos que começam com `=`, `+`, `-` ou `@`, para não virarem fórmula. Para o computador, use **Enviar ao computador**.

### Quando os dois lados mudaram

O mesmo campo pode ser mudado no celular e no computador antes de uma troca. Nenhum dos dois decide sozinho: o computador pergunta o que manter.

- Cada item de `cadastros` e `perfis` leva só os campos escritos no celular. `antes` tem os mesmos campos, com o valor do computador que o celular conhecia.
- O computador compara o valor dele com `antes`. Se é igual, só o celular mudou, e a mudança entra. Se é diferente de `antes` e do valor do celular, é uma divergência: fica o do computador até a escolha.
- `chave` identifica a edição. O computador devolve em `edicoes_recebidas` as que chegaram, aplicadas ou à espera da escolha, e só então o celular as apaga. A data não decide mais nada: uma edição que ainda não chegou ao computador não some quando vem um arquivo mais novo de lá.
- Editar de novo antes da troca gera outra chave, com tudo o que está pendente. `antes` continua com o valor original.
- `divergencias` é quantas escolhas faltam no computador. Com alguma, a tela do celular fica amarela e diz quantas são. O que for escolhido chega na troca seguinte.
- Campo apagado no celular não apaga o do computador.

O código fica em `Edit.kt`.

### Sincronizar por Bluetooth

O celular se anuncia e serve (GATT), por Bluetooth LE; o computador procura e conecta. A conexão com o bastão é outra e continua aberta.

| O quê | UUID |
|---|---|
| Serviço | `7b1e0001-5c3a-4f0e-9d52-6a1f0c8e2b10` |
| Controle: um JSON por mensagem, até 180 bytes | `7b1e0002-…` |
| Dados: posição (4 bytes, big-endian) e conteúdo, até 512 bytes no total | `7b1e0003-…` |

1. O celular mostra um código de 4 números, sorteado a cada vez, e o leva no anúncio. O computador mostra o mesmo código.
2. O computador manda `ola`, com a versão do formato e o código. O celular mostra **Permitir**. Só depois do toque responde `permitido`.
3. O computador pede com `trazer`. O celular manda `inicio`, com o tamanho, e o arquivo em gzip.
4. O computador confere, grava e responde `recebido`, com o SHA-256 do que gravou.
5. O computador manda o arquivo dele, já atualizado. O celular confere, grava e responde `recebido`.

Qualquer lado pode parar com `recusado` e um motivo pronto para mostrar.

- **Queda, pedaço fora de ordem, sobra ou 20 segundos sem dados** encerram a troca. O que estava chegando não é gravado, e o próximo sincronismo repete tudo sem duplicar.
- **A sessão é marcada como enviada antes de sair.** Se a confirmação do passo 4 se perder, o computador já a tem, e continuá-la no celular faria as leituras novas serem ignoradas lá.
- **O código não é senha.** Ele vai aberto no anúncio e serve para não ligar no aparelho errado. O programa também não cifra o conteúdo: quem captar o sinal de perto pode lê-lo.
- O celular atende um computador por vez, e só com a janela do código aberta.

### Regras da importação

Ficam em `inventario/armazenamento/celular.py`, no repositório do Inventário de Brincos:

- antes de importar, o banco é copiado para a pasta `antes_do_celular`, que guarda as 10 últimas cópias;
- o código de verificação é conferido de novo, e a linha que não confere é ignorada;
- as leituras passam pelas regras do estoque do computador, em ordem de data;
- **se o brinco mudou no computador depois da leitura no campo, vale o que está no computador**. O aviso diz quantas leituras não mudaram nada;
- uma data no futuro, por relógio adiantado, conta como a hora da importação;
- cada sessão aparece como "Celular: …", e a que está aberta no computador não é afetada;
- nas informações extras, um campo vazio no celular nunca apaga o que está no computador, e, se os dois lados mudaram, ele pergunta o que manter;
- cada contagem aparece em "Contagens anteriores", com os resultados do dia, e entra no histórico dos animais;
- o animal é achado pelo brinco ou pela marca de fogo. O número interno só desempata uma marca repetida;
- um ponto da fazenda que já chegou, mesmo que tenha sido alterado ou apagado lá, fica como está lá. O que tem coordenada, data ou precisão impossível é ignorado;
- fazenda e animais novos são cadastrados. Se o computador recusar um animal, por exemplo porque o brinco consta como vendido, só ele fica de fora;
- importar de novo não duplica sessões nem contagens;
- um arquivo que não confere é recusado inteiro, e um erro no meio não deixa a importação pela metade.

## 8. Aparência

O aplicativo segue o "Painel gigante" do programa do computador: a cor da tela inteira é a resposta, o que distingue um brinco do outro aparece bem grande, e o que se usa pouco fica no **•••**. As cores são as de `inventario/interface/web/estilo.css`, as frases são as de `textos.py`, e a letra é a Archivo, com [licença OFL](licencas/archivo-LICENCA.txt). Os três arquivos em `res/font` foram gerados do mesmo `archivo.woff2`.

Mudou uma cor ou uma frase em um dos programas? Mude no outro também.

## 9. Segurança e privacidade

- A internet só é usada para baixar o fundo do mapa e para procurar e baixar versão nova do aplicativo. Nada do que é anotado passa por ela: brincos, animais e pontos só saem do celular quando alguém os envia ou toca em Permitir.
- Ao baixar o mapa, o servidor do OpenFreeMap fica sabendo que região foi pedida, e não a posição exata nem os pontos.
- O arquivo é entregue apenas ao aplicativo escolhido na lista de compartilhar.
- O arquivo e a troca por Bluetooth não são cifrados pelo aplicativo. O SHA-256 mostra que o arquivo chegou inteiro, e não quem o mandou.
- Qualquer aplicativo do celular pode abrir o Bastão com um arquivo. Por isso, ele só entra depois de a pessoa confirmar.
- Todo arquivo tem limite de 20 MB, por arquivo ou por Bluetooth, também depois de descompactado. Um conteúdo fora do combinado é recusado, mesmo com o SHA-256 certo.
- O que vem do computador é gravado numa transação só: uma falha no meio não deixa o estoque novo com o rebanho velho.
- **A chave antiga que assinava o APK é pública**, porque está no repositório. Até a 0.16, alguém poderia fazer um APK falso que o Android aceitaria como atualização, se a pessoa o instalasse à mão. A chave do dono, descrita na seção 10, fecha essa porta do Android 9 em diante. Até o Android 8, que não conhece a troca de chave, a antiga continua valendo: nesses aparelhos, instale só o APK deste repositório.
- Para procurar versão nova, o aplicativo pede dois arquivos ao GitHub, que fica sabendo o endereço de internet do celular e a hora. Nada do que é anotado vai junto.
- O Android pode incluir o banco no backup da conta Google do aparelho, se esse backup estiver ligado.
- A localização é usada só para marcar os pontos da fazenda, com a tela deles aberta. Até o Android 11, o sistema também a exige para procurar aparelhos Bluetooth LE. As coordenadas ficam no celular até serem enviadas ao computador.
- **Ver no mapa** entrega as coordenadas daquele ponto ao aplicativo de mapas do celular.

## 10. Atualização pelo GitHub

### O que o aplicativo faz

A tela inicial pede `apk/versao.json` da `main` deste repositório, por `raw.githubusercontent.com`, no máximo uma vez por dia e só com ela aberta. Sem resposta, não avisa nada e tenta na próxima vez que a tela abrir.

```json
{"codigo": 21, "versao": "0.17", "formato": 7, "arquivo": "bastao-0.17.apk",
 "sha256": "c7a1…3172", "tamanho": 3492410, "novidades": ["…"]}
```

| Campo | Para quê |
|---|---|
| `codigo` | O `versionCode`. Só é versão nova se for maior que o instalado. |
| `versao` | O nome mostrado à pessoa. |
| `formato` | O `Envelope.VERSION` dessa versão. Se for outro, o aplicativo avisa para sincronizar antes e atualizar também o programa do computador. |
| `arquivo` | O nome do APK na mesma pasta. Só é aceito no molde `bastao-<números e pontos>.apk`: o arquivo não pode mandar o aplicativo buscar noutro lugar. |
| `sha256`, `tamanho` | O que o arquivo baixado tem de ter. |
| `novidades` | As linhas da entrada da versão em VERSOES.md, sem a formatação. |

Um `versao.json` fora desse molde é tratado como falta de internet. A resposta fica guardada: o botão **Atualizar** aparece também sem internet, e some quando a versão instalada alcança a publicada.

Ao tocar em **Atualizar**, o aplicativo consulta de novo, mostra as novidades e baixa o APK para a pasta de cache, num nome provisório. O SHA-256 é calculado enquanto o arquivo chega. Só com o tamanho e o SHA-256 certos ele recebe o nome final; qualquer diferença apaga o que chegou, e nada é instalado. Um arquivo já baixado e ainda igual ao publicado não é baixado de novo.

Antes de abrir o instalador, o aplicativo confere que o arquivo é mesmo o pacote `br.com.bastao` com o `codigo` anunciado. O arquivo é entregue ao instalador do Android pelo mesmo `FileProvider` dos arquivos de transferência, com permissão só de leitura. **O aplicativo não instala nada sozinho:** o Android mostra a pergunta dele, e a pessoa confirma. Na primeira vez, o Android também pede a permissão de instalar aplicativos (`REQUEST_INSTALL_PACKAGES`). Se a pessoa sair do aplicativo no meio, o download para e o instalador não abre depois.

No Android 6, o instalador não aceita o arquivo guardado pelo aplicativo: o botão abre a página do repositório.

### O que cada conferência garante

- **O SHA-256** mostra que o arquivo chegou inteiro e igual ao publicado. Ele vem do mesmo lugar que o arquivo: não mostra quem publicou.
- **A assinatura** mostra quem montou. O Android só aceita a atualização se ela for assinada pela chave do aplicativo instalado, ou por uma chave que a anterior reconheceu como sucessora. Essa conferência é do Android, não do aplicativo, e não dá para pular.
- **O número da versão** tem de ser maior: o Android recusa voltar a uma versão antiga.

### A chave do dono e a troca sem desinstalar

Até a 0.16, o APK era assinado com `app/debug.keystore`, que é pública. A chave do dono é uma chave EC P-256, criada no computador dele. Ela existe em dois lugares: no segredo `BASTAO_CHAVE` do GitHub (PKCS #8, sem senha, em base64) e na cópia do dono. `app/chave.pem` é o certificado dela.

`ferramentas/assinar.sh` monta, a cada versão, a **linhagem** do APK Signature Scheme v3: um registro, assinado pela chave antiga, de que a chave nova a substitui. O APK é assinado assim:

| Android | O que vale |
|---|---|
| 9 ou mais novo (API 28+) | A chave nova, com a linhagem. O aplicativo assinado com a chave antiga é atualizado sem desinstalar, e os dados ficam. |
| 6 a 8 | A chave antiga (esquemas v1 e v2), porque essas versões não conhecem a troca. |

Na linhagem, a chave antiga fica com duas capacidades: ter sido a dona dos dados instalados e a dona das permissões que o aplicativo declara. A segunda é necessária porque o aplicativo declara uma permissão própria (`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, do androidx): sem ela, o Android recusa a atualização com `INSTALL_FAILED_DUPLICATE_PERMISSION`, como aconteceu com a 0.17.1 num realme com Android 16. A chave antiga **não** pode trazer o aplicativo de volta para si (`rollback` desligado), nem compartilhar usuário ou contas. Depois da primeira atualização, um APK assinado só com a chave antiga é recusado pelo Android 9 ou mais novo. O script termina conferindo que o Android 9 enxerga a chave nova, e nenhuma outra.

### Quem publica

`.github/workflows/publicar.yml` roda a cada envio para a `main` ou para um ramo `claude/…`. Se o `versionCode` do código é diferente do que está em `apk/versao.json`, ele roda os testes, monta, assina, troca o APK da pasta `apk/` pelo novo, escreve o `versao.json` e grava tudo no mesmo ramo. Sem o segredo, a montagem falha com aviso e nada é publicado. Um teste do repositório confere que o `versao.json` publicado bate com o APK que está ao lado dele.

Quem pode enviar código para este repositório consegue um APK assinado. Por isso, só o dono e quem ele autoriza devem ter essa permissão. Contribuições de fora (forks) não recebem o segredo.

### Limites

- A atualização pelo aplicativo foi testada em simulação: aviso, novidades, download, arquivo trocado, cortado ou maior, pacote de outro aplicativo, falta de internet, saída no meio e a limpeza depois de atualizado. A troca de chave foi conferida com o `apksigner`; no aparelho, a primeira tentativa (0.17.1) foi recusada, e a correção é a 0.17.2.
- O Google anunciou que, a partir de 2027, o Android pode recusar aplicativos de quem não se registrou como desenvolvedor, também fora da Play Store. Em 30/12/2026, isso só vale para as lojas participantes. A instalação pelo cabo (adb) continua livre, e há um registro gratuito para distribuição limitada.

## 11. Testes

Os testes no repositório cobrem o código de verificação (inclusive todas as trocas possíveis de um dígito e todos os cortes da linha de exemplo), a montagem das linhas, os formatos de número, as regras do estoque, da contagem, do manejo e do perfil, a escolha da posição do GPS, a força do sinal, a leitura e a guarda do mapa, os comandos do bastão, os arquivos nos dois sentidos, a conversa por Bluetooth e a atualização: a leitura do `versao.json`, o download conferido e a recusa de arquivo diferente.

Também foram simulados, fora do repositório:

- conexão, queda, reconexão e espera esgotada com um bastão Bluetooth LE simulado, no Android 11 e no 15;
- a procura fora da tela, por Bluetooth LE e SPP: para depois de 10 minutos, volta com o aplicativo, e uma queda curta no meio de um manejo não perde a leitura seguinte;
- leitura, repetição, recusa, ficha, número digitado e modo teclado, no Android 7 e no 15;
- atualização do banco das versões 0.2 e 0.7;
- acerto da hora, bateria, respostas atrasadas ou ausentes e leitura com temperatura, no Android 11 e no 15;
- a contagem inteira, no Android 15: animal de fora, repetido, sem cadastro, contado na mão e tirado da lista;
- arquivos do rebanho com um dado trocado e de outro tipo;
- apagar a memória do bastão, com número que muda no meio, resposta ausente e leituras que restam, no Android 11 e no 15;
- o ciclo completo: entrada, saída, conferência e contagem num celular vazio, importação, duas vezes, no programa do computador, volta do estoque para o celular e um segundo envio;
- a sincronização por Bluetooth entre o aplicativo e o código do programa do computador, com o rádio simulado, no Android 11 e no 15: dois sincronismos seguidos, cancelamento, recusa, queda no meio, um bit trocado e um segundo computador;
- o manejo, no Android 15: D8 de uma IATF começada no computador, pesagem, diagnóstico, IATF nova em fazenda nova e perfil editado, com ida e volta pelo código do programa do computador, duas vezes, e a atualização do banco da 0.9;
- o manejo em lote, no Android 15, com o código do programa do computador: lista vinda de lá, mudança no meio, correção de um animal, troca de brinco aceita e recusada, animal sem chip, lista criada e apagada aqui, rebanho novo recebido antes do envio, brinco e lote mudados dos dois lados, e a atualização do banco da 0.11;
- os dois modos, no Android 15, com o código do programa do computador: contagem com troca de brinco no meio, trocas desfeitas, consulta que não grava, e cada registro novo da resposta à planilha do Fertili 360;
- os pontos, no Android 15, com GPS simulado e o código do programa do computador: permissão negada, GPS desligado, espera, posição fraca, sem sinal, desfazer, tipo escrito, tela pequena, ida e volta por arquivo com ponto alterado e apagado lá, e a atualização do banco da 0.13. Por Bluetooth, com o rádio simulado, no Android 11 e no 15;
- o mapa, no Android 15, com quadrados reais de outro lugar e um servidor simulado: pequeno e aberto, arrastar, voltar, com mapa guardado, sem internet, em tela pequena, e a escolha da área em pé e deitado (cantos, arrastar, limite e download);
- a tela inicial em pé e deitada, com letra normal e grande e com o aviso de uma troca;
- a atualização, no Android 15, com um GitHub simulado: o botão, as novidades, o download conferido, arquivo com um byte trocado, pacote de outro aplicativo, sem internet, versão que muda o formato, saída no meio do download e a limpeza depois de atualizado. O botão na barra de cima em telas de 320 e 360 dp, com letra normal e grande e o nome do bastão comprido.
- o pente fino de 30/12/2026, no Android 15, com o código do programa do computador: troca de brinco com leitura ruim no meio, girar a tela e fechar a janela; pergunta de peso que sobrevive a leitura corrompida; toque duplo; animal vendido com o mesmo número; fazenda renomeada; mudança de fuso; ponto interrompido. São 45 simulações, e todas passam.

- a balança, no Android 11 e no 15, e a venda, no 15, com uma balança Bluetooth simulada e o código do programa do computador: peso firme e balançando, mensagem partida em pedaços, formato desconhecido, peso digitado, confirmação ligada e desligada, pesagem no manejo, telas pequenas e letra grande, ida e volta de uma venda de 6 animais com o mesmo total ao centavo dos dois lados e segundo envio sem duplicar.

### Pente fino de 30/12/2026 (versão 0.18)

Cinco revisores olharam os dois programas. No aplicativo, as decisões que saíram dali:

- **A troca de brinco e a pergunta em aberto são estado que uma leitura ruim não pode apagar.** `BastaoApp.receive` devolve a leitura corrompida ou não reconhecida sem tocar em `waiting` nem em `swapping`.
- **O manejo é o trabalho, e não o item.** `HandlingStore.finishedJobs()` agrupa pela coluna `job`, que já existia. A tela, o histórico e a contagem do que falta enviar usam o grupo. O arquivo de troca continua mandando item por item: o formato não mudou.
- **Um lugar só para a troca.** `ReaderActivity.sendToComputer` mostra o que falta enviar sem marcar nada como enviado (`pendingText`) e a hora da última troca (`BastaoApp.exchangedAt`, gravada quando um arquivo do computador entra).
- **O dia do manejo é do fuso em que foi feito.** O fuso fica guardado, e a mudança de fuso do celular não desloca as datas.
- **O toque duplo é ignorado** nos botões do rodapé (400 ms).

O que ficou de fora está na lista de limites do [pente fino no repositório do computador](https://github.com/TheKing1248/inventario-brincos/blob/main/docs/REVISAO_2026-12-30.md).

## 12. Limites conhecidos

- **A balança S3 de verdade nunca foi ligada ao aplicativo.** O formato do peso dela no Bluetooth não é conhecido, e a leitura automática pode precisar de um acerto depois da primeira ligação. O aplicativo não sabe a unidade: a balança tem de estar em kg.
- **Apagar um campo no celular não apaga no computador:** campo vazio nunca apaga o que está lá, e o valor volta na próxima sincronização.
- **O teste com o bastão real está no começo.** Em 22/12/2026, a versão 0.5 leu brincos num realme RMX3938, e a hora do bastão estava certa depois de conectar. Ela já tinha sido acertada antes por outro aplicativo, e por isso ainda não prova o acerto feito por este. O resto, inclusive tudo o que é novo desde a 0.8, só foi testado em simulação.
- **Os pontos por GPS não foram testados num celular de verdade.** A precisão real depende do aparelho, do céu aberto e do tempo parado. O erro em metros é uma estimativa do próprio GPS.
- **O mapa ainda não foi baixado do servidor de verdade:** o ambiente em que o aplicativo é montado não tem acesso a ele.
- A cerca é um ponto, e não uma linha. O aplicativo não mede distância nem área.
- No Android 7, só a posição dos elementos da tela foi conferida: o simulador não desenha essa versão corretamente.
- A fórmula do código foi confirmada com três brincos.
- Nem o envio de arquivo nem a sincronização por Bluetooth foram testados em aparelhos reais. Alguns celulares não conseguem se anunciar por Bluetooth LE: neles, o aplicativo avisa, e resta o arquivo.
- Fazenda, lote, chip e brinco numerado de um animal só mudam no computador ou por um manejo de lote ou de troca de brinco. Um animal sem chip, brinco e marca de fogo não é reconhecido na volta: ele entra no aviso de linhas ignoradas.
- O aplicativo não busca as leituras guardadas na memória do bastão. **Apagá-las sem copiar antes é perdê-las.**
- O aplicativo não está na Play Store. A atualização é pela pasta `apk/` deste repositório.
