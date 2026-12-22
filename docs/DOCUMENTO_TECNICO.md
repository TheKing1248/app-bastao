# Leitura e transferência de identificação eletrônica bovina com bastão RFID e celular

Documento técnico do aplicativo Bastão. Versão 0.3, 22 de dezembro de 2026.

## Resumo

O aplicativo transforma um celular Android em coletor de campo para um bastão leitor de chips bovinos. Cada leitura chega por Bluetooth LE com um código de verificação. O aplicativo recalcula esse código, recusa a leitura que não confere e grava as demais num banco local. As leituras, com informações extras por animal, seguem para o programa do computador num arquivo CSV, que pode ser importado várias vezes sem duplicar dados.

## 1. Problema

O número de um chip tem 15 dígitos. Copiado à mão, ou recebido com um dígito trocado, ele aponta para outro animal, ou para nenhum. No curral também não há computador por perto, e muitas vezes não há internet.

O aplicativo precisa, portanto:

1. receber o número direto do bastão;
2. provar que ele chegou como o bastão mandou;
3. guardar tudo sem depender de internet;
4. entregar os dados ao Inventário de Brincos, que é onde fica o cadastro definitivo.

## 2. Visão geral

```
 chip ──134,2 kHz──▶ bastão ──Bluetooth LE──▶ aplicativo ──arquivo CSV──▶ Inventário de Brincos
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
| `VerificationCode.kt` | Calcula e confere o código de verificação |
| `TagParser.kt` | Extrai o número do chip da linha |
| `ReadingStore.kt` | Banco SQLite |
| `TransferFile.kt` | Gera o arquivo para o computador |
| `BastaoApp.kt` | Estado que sobrevive à rotação da tela: conexão, lote, última leitura |
| `MainActivity.kt` | Tela |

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

O bastão pode mandar uma linha `ERROR` depois de uma leitura boa. Ela é ignorada.

Também são aceitos bastões de Bluetooth clássico, bastões em modo teclado e os formatos `985 155000012939`, `985155000012939`, `0982 000123456789`, `1000000985155000012939` e `8000F66416B8808B` (hexadecimal).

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

- Um chip entra **uma vez por lote**, por regra do próprio banco (`UNIQUE(batch_id, number)`).
- As informações extras pertencem ao chip, e não à leitura: valem em qualquer lote.
- `raw_line` guarda a linha original com o código, e por isso a conferência pode ser refeita a qualquer momento, inclusive no computador.
- Uma leitura recusada não entra no banco. As últimas 100 linhas recebidas, boas ou não, ficam na memória até o aplicativo fechar, em **••• → Dados recebidos do bastão**.
- Apagar um lote ou uma leitura não apaga as informações extras do chip.

## 6. Transferência para o computador

### Por que um arquivo

O arquivo funciona sem internet, pode ir por Bluetooth, WhatsApp, e-mail ou Drive, serve de cópia de segurança e abre no Excel. Uma conexão direta entre os dois programas exigiria os dois abertos ao mesmo tempo e um protocolo próprio, sem ganho para o uso no curral.

### Formato

CSV em UTF-8 com BOM, separado por `;`, com uma linha por leitura, na ordem em que foram feitas.

| Coluna | Conteúdo |
|---|---|
| `chip` | 15 dígitos |
| `numero_visual`, `descricao`, `local`, `observacao` | Informações extras. A coluna sai do arquivo quando nenhum chip a usa |
| `lote` | Lote no celular |
| `lido_em` | Data e hora da leitura, `AAAA-MM-DD HH:MM:SS`, no fuso do celular |
| `alterado_em` | A mais recente entre a leitura e a edição das informações extras |
| `tipo_chip` | `FDXB`, `HDX` ou vazio |
| `codigo` | Código de verificação recebido |
| `linha_do_bastao` | Linha original; vazia se o número foi digitado |

Textos que começam com `=`, `+`, `-` ou `@` recebem um apóstrofo, para o Excel não os tratar como fórmula. O programa do computador retira esse apóstrofo.

### Regras da importação

Ficam em `inventario/armazenamento/celular.py`, no repositório do Inventário de Brincos:

- o código de verificação é conferido de novo, e a linha que não confere é ignorada;
- um brinco novo entra no estoque; a situação de um brinco já cadastrado não muda;
- um campo vazio no celular nunca apaga o que está no computador;
- com valores diferentes dos dois lados, vale o mais recente;
- cada lote vira uma sessão "Celular: nome do lote", com as datas das leituras;
- importar de novo não duplica: uma leitura é reconhecida pelo chip, pela data e pela linha original;
- é tudo ou nada: um erro no meio não deixa a importação pela metade.

### Versões anteriores do programa do computador

Uma versão sem suporte ao celular também abre o arquivo, com três diferenças: importa só o cadastro, sem as leituras; um campo vazio **apaga** o que já estava preenchido no computador; e o apóstrofo contra fórmulas fica no texto. Use a versão com suporte ao celular.

## 7. Segurança e privacidade

- O aplicativo não tem permissão de internet. Os dados só saem do celular quando alguém os envia.
- O arquivo é entregue apenas ao aplicativo escolhido na lista de compartilhar.
- O arquivo não é cifrado: quem o receber pode ler tudo.
- O Android pode incluir o banco no backup da conta Google do aparelho, se esse backup estiver ligado.
- A permissão de localização só é pedida até o Android 11, onde o sistema a exige para procurar aparelhos Bluetooth LE. O aplicativo não usa a localização.

## 8. Testes

Os testes no repositório cobrem o código de verificação (inclusive todas as trocas possíveis de um dígito e todos os cortes da linha de exemplo), a montagem das linhas, os formatos de número e o arquivo de transferência.

Antes da versão 0.3 também foram simulados, fora do repositório:

- conexão, queda, reconexão e espera esgotada com um bastão Bluetooth LE simulado, no Android 11 e no 15;
- leitura, repetição, recusa, ficha, número digitado e modo teclado, no Android 7 e no 15;
- atualização do banco da versão 0.2;
- o caminho completo: arquivo gerado pelo aplicativo e importado duas vezes pelo programa do computador.

## 9. Limites conhecidos

- **Nada foi testado ainda com o bastão real ligado ao celular.** O formato vem dos registros feitos no computador.
- A fórmula do código foi confirmada com três brincos.
- A transferência vai só do celular para o computador.
- O aplicativo não busca as leituras guardadas na memória do bastão.
- O APK usa uma chave de teste e não serve para a Play Store.
