# Leitura e transferência de identificação eletrônica bovina com bastão RFID e celular

Documento técnico do aplicativo Bastão. Versão 0.7, 22 de dezembro de 2026.

## Resumo

O aplicativo transforma um celular Android em coletor de campo para um bastão leitor de chips bovinos. Cada leitura chega por Bluetooth LE com um código de verificação. O aplicativo recalcula esse código, recusa a leitura que não confere e grava as demais num banco local. O rebanho cadastrado no computador vai para o celular num arquivo, e com ele o aplicativo identifica cada animal e faz a contagem do rebanho no curral. Leituras, informações extras e contagens voltam noutro arquivo, que pode ser importado várias vezes sem duplicar dados. Cada etapa da troca é conferida: a leitura por um CRC-16, os comandos do bastão por uma soma e os arquivos por um SHA-256.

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
 chip ──134,2 kHz──▶ bastão ──Bluetooth LE──▶ aplicativo ◀──rebanho────── Inventário de Brincos
                                               │  │  ──leituras e──▶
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
| `LineFramer.kt` | Junta os pedaços recebidos em linhas inteiras |
| `ReaderCommands.kt` | Comandos de hora e bateria, e separação das respostas do bastão |
| `VerificationCode.kt` | Calcula e confere o código de verificação |
| `TagParser.kt` | Extrai o número do chip da linha |
| `ReadingStore.kt` | Banco SQLite: criação, lotes e leituras |
| `HerdStore.kt` | Rebanho e contagens, no mesmo banco |
| `Herd.kt` | Animal, fazenda e leitura do arquivo do rebanho |
| `Counting.kt` | Regras da contagem |
| `Envelope.kt` | Verificação dos arquivos trocados com o computador |
| `TransferFile.kt` | Gera o arquivo para o computador |
| `Palette.kt`, `Label.kt`, `CardAdapter.kt` | Cores, forma de mostrar um brinco e cartões das leituras |
| `BastaoApp.kt` | Estado que sobrevive à rotação da tela: conexão, modo, lote, última leitura |
| `ReaderActivity.kt` | O que as duas telas têm em comum: bastão, painel, arquivos |
| `MainActivity.kt` | Tela Leitura |
| `CountActivity.kt` | Tela Contagem |

Fora o próprio Android, a única biblioteca é a `androidx.core`, usada para entregar o arquivo a outros aplicativos com segurança.

## 3. O bastão

| Item | Valor |
|---|---|
| Identificação na tela | "LF RFID Reader", versão 4.55, sem marca |
| Nome no Bluetooth | `RFID_UART` (módulo MUYU MY-BT102) |
| Modos | BLE, SPP e HID; o recomendado é o BLE |
| Serviço e característica (BLE) | FFE0 e FFE1, por notificação, sem pareamento |
| Chips | ISO 11784/11785, FDX-B e HDX, 134,2 kHz |

Cada leitura é uma linha de texto:

```
UFDXB    901 025000195597*BBC5\r
 └─┬┘    └┬┘ └────┬─────┘ └┬─┘
 tipo   país ou   número   código de
        fabric.   do animal verificação
```

O Bluetooth LE pode partir a linha em pedaços, e por isso o aplicativo só a processa no fim (`\r`). Se o fim não chegar em 0,4 segundo, a linha é aceita só se já estiver completa. Uma linha do `RFID_UART` sem o código nunca é considerada completa.

Um chip que mede temperatura manda o valor depois do número: `UFDXB    900 000000000001 38.5*CCCC` (número fictício). O código de verificação cobre a temperatura também. Ela é mostrada em °C na leitura e não ocupa coluna no banco, porque já está na linha original. Um chip entra uma vez por lote: numa releitura, o painel mostra a temperatura nova, mas a gravada continua sendo a primeira. Ainda não se sabe com que precisão o chip mede, e por isso o valor não deve ser usado como diagnóstico.

O bastão pode mandar uma linha `ERROR` depois de uma leitura boa. Ela é ignorada.

Também são aceitos bastões de Bluetooth clássico, bastões em modo teclado e os formatos `985 155000012939`, `985155000012939`, `0982 000123456789`, `1000000985155000012939` e `8000F66416B8808B` (hexadecimal).

### Comandos enviados ao bastão

Ao conectar no `RFID_UART` por Bluetooth LE, o aplicativo manda dois comandos pela característica FFE1. A bateria é perguntada de novo a cada 5 minutos.

| Função | Pedido | Resposta |
|---|---|---|
| Acertar a hora | `0A FF 08 20 AA MM DD hh mm ss CONF` | `0B 00 02 00 F3` |
| Ler a bateria | `0A FF 02 25 D0` | `0B 00 03 00 PP CONF`, com a porcentagem em `PP` |

- `CONF` é o complemento de dois da soma dos bytes anteriores. A hora é a do celular, com ano de dois dígitos.
- A resposta não diz a que pedido pertence. Por isso vai um comando por vez, com espera de até 2 segundos, e o tamanho da resposta é conferido.
- As respostas são binárias e chegam pelo mesmo caminho das leituras. Elas são separadas antes da montagem das linhas, porque uma bateria em 13% é o byte `0D`, igual ao fim de linha.
- O acerto automático é silencioso; se o bastão não aceitar, o aplicativo avisa uma vez e continua lendo.
- **••• → Acertar data e hora do bastão** repete o acerto e mostra a data e a hora que o bastão aceitou. É sempre a hora do celular: uma hora escolhida à mão seria trocada na conexão seguinte.
- Outros bastões e a conexão SPP não recebem nenhum comando.

Os comandos foram descobertos e confirmados numa gravação do bastão real, descrita em [DATA_E_HORA_DO_BASTAO.md](https://github.com/TheKing1248/inventario-brincos/blob/claude/project-thread-bruvie/docs/DATA_E_HORA_DO_BASTAO.md). **O aplicativo não tem, e não deve ter, o comando `42`, que apaga as leituras guardadas, nem o `23`, que grava ajustes de função desconhecida.** Um teste garante que só existem os dois da tabela.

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
| `batch` (lote) | `id`, `name` |
| `reading` (leitura) | `id`, `batch_id`, `number`, `read_at`, `chip_type`, `raw_line` |
| `tag_info` (informações extras) | `number`, `visual_number`, `description`, `place`, `note`, `updated_at` |
| `farm` (fazenda) | `id`, `name` |
| `animal` | `id`, `chip`, `visual`, `brand`, `name`, `category`, `farm_id`, `lot`, `paddock`, `status` |
| `counting` (contagem) | `id`, `name`, `farm_id`, `farm_name`, `lot`, `responsible`, `started_at`, `finished_at` |
| `count_item` (item da contagem) | `id`, `counting_id`, `animal_id`, `chip`, `visual`, `brand`, `label`, `read_at`, `result`, `detail`, `raw_line` |

- Um chip entra **uma vez por lote**, por regra do próprio banco (`UNIQUE(batch_id, number)`).
- As informações extras pertencem ao chip, e não à leitura: valem em qualquer lote.
- `raw_line` guarda a linha original com o código, e por isso a conferência pode ser refeita a qualquer momento, inclusive no computador.
- Uma leitura recusada não entra no banco. As últimas 100 linhas recebidas, boas ou não, ficam na memória até o aplicativo fechar, em **••• → Dados recebidos do bastão**.
- `farm` e `animal` são uma cópia do computador, trocada inteira a cada recebimento. O celular não altera o cadastro de animais.
- `count_item` guarda a identificação do animal, e não só o número interno. Assim, um rebanho novo não muda contagens antigas.
- Apagar um lote ou uma leitura não apaga as informações extras do chip.

## 6. Contagem do rebanho

As regras são as mesmas de `inventario/contagem.py`, no programa do computador. **Esperados** são os animais com situação "rebanho" na fazenda e, se escolhido, no lote. O nome do lote não diferencia maiúsculas.

| Resultado | Quando | Cor |
|---|---|---|
| `contado` | O animal é esperado ali | Verde |
| `outro_lote` / `outra_fazenda` | O animal consta em outro lugar; o lugar aparece no painel | Amarelo |
| `sem_animal` | O chip não está em nenhum animal | Vermelho |
| `faltando` | Gravado ao finalizar, para cada esperado que não passou | |

- Um animal conta uma vez só. A segunda leitura avisa "Já foi contado".
- Animal vendido, morto ou desaparecido não é contado, e o painel mostra a situação dele.
- O animal sem chip é contado pelo brinco numerado ou pela marca de fogo. Se o número existir em mais de um animal, o aplicativo pergunta qual é.
- Só há uma contagem aberta por vez, e ela continua aberta se o aplicativo fechar. Não é possível receber outro rebanho enquanto ela estiver aberta, porque a lista de quem falta mudaria no meio.
- Finalizar grava a lista de quem faltou, que não muda mais.

## 7. Troca de dados com o computador

### Por que um arquivo

O arquivo funciona sem internet, pode ir por Bluetooth, WhatsApp, e-mail ou Drive, e serve de cópia de segurança. Uma conexão direta entre os dois programas exigiria os dois abertos ao mesmo tempo e um protocolo próprio, sem ganho para o uso no curral.

### Verificação

Os dois arquivos têm o mesmo envelope, em JSON e UTF-8. O conteúdo vai dentro dele, como texto:

```json
{"formato": "rebanho-para-o-celular", "versao": 2, "sha256": "0eda766d…", "conteudo": "{\"fazendas\": …}"}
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

Formato `rebanho-para-o-celular`, gerado na tela **Celular**, em **Levar o rebanho**. O conteúdo:

```json
{"gerado_em": "2026-12-22 10:00:00",
 "fazendas": [{"id": 1, "nome": "Boa Vista"}],
 "animais": [{"id": 7, "chip": "901025000195597", "visual": "V-AMARELO-0123", "marca_fogo": "", "nome": "",
              "sexo": "F", "categoria": "Vaca", "raca": "", "fazenda_id": 1, "lote": "A", "pasto": "",
              "situacao": "rebanho"}]}
```

Vão os animais de todas as situações, para o aplicativo avisar quando passa um que consta como vendido. Se o arquivo for recusado, o rebanho anterior fica como estava.

### Do celular para o computador

Formato `celular-para-o-computador`, com todas as leituras e as contagens finalizadas. O conteúdo:

```json
{"gerado_em": "2026-12-22 18:12:52",
 "leituras": [{"chip": "901025000195597", "numero_visual": "0123", "lote": "Curral",
               "lido_em": "2026-12-22 08:00:00", "alterado_em": "2026-12-22 08:03:10", "tipo_chip": "FDXB",
               "codigo": "BBC5", "linha_do_bastao": "UFDXB    901 025000195597*BBC5"}],
 "contagens": [{"nome": "Balanço 2026", "fazenda": "Boa Vista", "lote": "A", "responsavel": "Ana",
                "inicio": "2026-12-22 07:50:00", "fim": "2026-12-22 09:00:00",
                "itens": [{"animal": 7, "chip": "901025000195597", "visual": "V-AMARELO-0123", "marca_fogo": "",
                           "lido_em": "2026-12-22 08:00:00", "resultado": "contado", "detalhe": "",
                           "linha_do_bastao": "UFDXB    901 025000195597*BBC5"}]}]}
```

- `temperatura`, em °C, aparece na leitura quando o chip mede. O valor também está em `linha_do_bastao`.
- Nas leituras, um campo sem dado não aparece. `descricao`, `local` e `observacao` completam as informações extras.
- As datas estão no fuso do celular. `alterado_em` é a mais recente entre a leitura e a edição das informações extras.
- `linha_do_bastao` fica vazia quando o número foi digitado ou o animal foi contado na mão.
- O arquivo é compartilhado com o tipo `text/plain`, porque o Bluetooth do Android só aceita uma lista fixa de tipos, que não inclui JSON nem CSV.

**••• → Enviar planilha** gera um CSV para o Excel, só com as leituras: separado por `;`, com BOM e com um apóstrofo antes de textos que começam com `=`, `+`, `-` ou `@`, para não virarem fórmula. Para o computador, use **Enviar ao computador**.

### Regras da importação

Ficam em `inventario/armazenamento/celular.py`, no repositório do Inventário de Brincos:

- o código de verificação é conferido de novo, e a linha que não confere é ignorada;
- um brinco novo entra no estoque; a situação de um brinco já cadastrado não muda;
- um campo vazio no celular nunca apaga o que está no computador;
- com valores diferentes dos dois lados, vale o mais recente;
- cada lote vira uma sessão "Celular: nome do lote", com as datas das leituras;
- um arquivo que não confere é recusado inteiro;
- cada contagem aparece em "Contagens anteriores", com os resultados do dia, e entra no histórico dos animais;
- o animal é achado pelo brinco ou pela marca de fogo. O número interno só desempata uma marca repetida;
- importar de novo não duplica leituras nem contagens;
- é tudo ou nada: um erro no meio não deixa a importação pela metade.

## 8. Aparência

O aplicativo segue o "Painel gigante" do programa do computador: a cor da tela inteira é a resposta, o que distingue um brinco do outro aparece bem grande, e o que se usa pouco fica no **•••**. As cores são as de `inventario/interface/web/estilo.css`, as frases são as de `textos.py`, e a letra é a Archivo, com [licença OFL](licencas/archivo-LICENCA.txt). Os três arquivos em `res/font` foram gerados do mesmo `archivo.woff2`.

Mudou uma cor ou uma frase em um dos programas? Mude no outro também.

## 9. Segurança e privacidade

- O aplicativo não tem permissão de internet. Os dados só saem do celular quando alguém os envia.
- O arquivo é entregue apenas ao aplicativo escolhido na lista de compartilhar.
- O arquivo não é cifrado: quem o receber pode ler tudo.
- O Android pode incluir o banco no backup da conta Google do aparelho, se esse backup estiver ligado.
- A permissão de localização só é pedida até o Android 11, onde o sistema a exige para procurar aparelhos Bluetooth LE. O aplicativo não usa a localização.

## 10. Testes

Os testes no repositório cobrem o código de verificação (inclusive todas as trocas possíveis de um dígito e todos os cortes da linha de exemplo), a montagem das linhas, os formatos de número, as regras da contagem, o arquivo do rebanho e o arquivo de transferência.

Também foram simulados, fora do repositório:

- conexão, queda, reconexão e espera esgotada com um bastão Bluetooth LE simulado, no Android 11 e no 15;
- leitura, repetição, recusa, ficha, número digitado e modo teclado, no Android 7 e no 15;
- atualização do banco da versão 0.2;
- acerto da hora, bateria, respostas atrasadas ou ausentes e leitura com temperatura, no Android 11 e no 15;
- a contagem inteira, no Android 15: animal de fora, repetido, sem cadastro, contado na mão e tirado da lista;
- arquivos do rebanho com um dado trocado e de outro tipo;
- a ida e volta: rebanho gerado pelo programa do computador, contagem no aplicativo e importação, duas vezes, no programa.

## 11. Limites conhecidos

- **O teste com o bastão real está no começo.** Em 22/12/2026, a versão 0.5 leu brincos num realme RMX3938, e a hora do bastão estava certa depois de conectar. Ela já tinha sido acertada antes por outro aplicativo, e por isso ainda não prova o acerto feito por este. A bateria, a contagem e a troca de dados só foram testadas em simulação.
- O programa do computador ainda não mostra a temperatura.
- No Android 7, só a posição dos elementos da tela foi conferida: o simulador não desenha essa versão corretamente.
- A fórmula do código foi confirmada com três brincos.
- O envio por Bluetooth ainda não foi testado num aparelho real.
- O cadastro de animais só é alterado no computador. Um animal sem chip, brinco e marca de fogo não é reconhecido na volta: ele entra no aviso de linhas ignoradas.
- O aplicativo não busca as leituras guardadas na memória do bastão.
- O APK usa uma chave de teste e não serve para a Play Store.
