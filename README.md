# Bastão

Aplicativo Android que recebe por Bluetooth os números dos chips bovinos lidos pelo bastão, organiza em lotes e exporta.

## Situação

Versão 0.2 (22/12/2026). Os testes usam um bastão simulado, com uma linha real registrada pelo programa do computador. **Ainda falta testar com o bastão de verdade.**

## O que faz

- Conecta ao bastão e reconecta sozinho se a conexão cair.
- Grava cada chip uma vez por lote e avisa, na tela e com vibração, quando é repetido.
- Guarda tudo no aparelho e funciona sem internet.
- Exporta o lote em planilha CSV (abre no Excel) ou como lista de texto.
- Aceita número digitado e bastão em modo teclado.

## Como usar

1. Instale o APK e autorize a instalação de fora da Play Store.
2. Ligue o bastão, toque em **Conectar** e autorize o Bluetooth. Até o Android 11, o sistema pede localização para procurar aparelhos: deixe a localização ligada.
3. Toque no bastão na lista. O `RFID_UART` não precisa ser pareado.
4. Leia os chips. Toque e segure em uma leitura para apagá-la.
5. Use **Lotes** para criar ou trocar de lote, **Enviar** para mandar a lista e **Planilha** para salvar o CSV.

Se aparecer "Não reconhecido", o botão **Dados** mostra exatamente o que o bastão enviou.

## Bastões

| Tipo | Como conecta |
|---|---|
| `RFID_UART` (módulo MUYU MY-BT102) | Bluetooth LE, serviço FFE0, característica FFE1, sem pareamento |
| Outros Bluetooth LE | Escuta todas as características que notificam |
| Bluetooth clássico | Perfil SPP, com o bastão em modo Slave (Escravo) e pareado antes nas configurações do Android ("Parear outro") |

O bastão usado neste projeto não tem marca. A tela dele mostra "LF RFID Reader", versão 4.55, e ele tem três modos Bluetooth: BLE, SPP e HID. Deixe em **BLE**.

Formatos aceitos (o texto depois de `*` é ignorado):

```
UFDXB    901 025000195597*BBC5
985 155000012939
985155000012939
0982 000123456789
1000000985155000012939
8000F66416B8808B
```

O número tem 15 dígitos: 3 do país ou fabricante (Brasil é 076) e 12 do animal.

## Código

Kotlin, sem bibliotecas além do Android. Em `app/src/main/java/br/com/bastao/`:

| Arquivo | Função |
|---|---|
| `MainActivity.kt` | Tela |
| `BastaoApp.kt` | Conexão e lote atual, que sobrevivem à rotação da tela |
| `ReaderSearch.kt` | Busca dos bastões |
| `BleConnection.kt` | Bluetooth LE |
| `ReaderConnection.kt` | Bluetooth clássico (SPP) |
| `LineFramer.kt` | Junta os pedaços recebidos em linhas |
| `TagParser.kt` | Extrai o número do chip |
| `ReadingStore.kt` | Banco SQLite |
| `CsvExport.kt` | Planilha |

## Gerar o APK

Com JDK 17 ou mais novo e o SDK do Android 36:

```
./gradlew testDebugUnitTest assembleDebug
```

O APK sai em `app/build/outputs/apk/debug/`. Ele é assinado com `app/debug.keystore`, uma chave só de teste, para que uma versão nova atualize a anterior. A Play Store exige uma chave própria, que não deve ficar no repositório.

## Versões

- **0.2** (22/12/2026): Bluetooth LE, busca do bastão dentro do app, linha do `RFID_UART` e país com 4 dígitos.
- **0.1** (22/12/2026): Bluetooth clássico, lotes, planilha e envio da lista.
