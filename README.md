# Bastão

Aplicativo Android que lê chips de gado com o bastão, confere cada número, guarda tudo no celular e passa os dados para o [Inventário de Brincos](https://github.com/TheKing1248/inventario-brincos), o programa do computador.

![Telas do aplicativo](docs/imagens/telas.png)

**Versão atual: 0.3.** Os testes usam um bastão simulado, com o formato registrado do bastão real. Ainda falta testar com o bastão de verdade.

| Documento | Conteúdo |
|---|---|
| Este README | O que é, como usar e como gerar o APK |
| [Documento técnico](docs/DOCUMENTO_TECNICO.md) | Como funciona por dentro e por quê: bastão, código de verificação, banco, arquivo de transferência, limites |
| [Versões](VERSOES.md) | O que mudou em cada versão |

## O que faz

- Conecta ao bastão por Bluetooth e reconecta sozinho.
- Confere o **código de verificação** de cada leitura e recusa as que chegaram com erro.
- Guarda cada chip uma vez por lote, com data e hora.
- Aceita **informações extras** por chip: número visual, descrição, local ou pasto e observação.
- **Envia tudo ao computador** num arquivo.
- Funciona sem internet.

## Como usar

1. Instale o APK e autorize a instalação de fora da Play Store.
2. Deixe o bastão no modo **BLE** e ligado. Toque em **Conectar** e escolha o bastão na lista. Não precisa parear. Até o Android 11, a localização do celular precisa estar ligada para a busca funcionar.
3. Leia os chips. O painel mostra o resultado:

| Cor | Significado |
|---|---|
| Verde | Gravado |
| Amarelo | Já está neste lote |
| Vermelho | Leitura com erro; leia de novo |

4. Toque no painel ou em uma leitura da lista para preencher as informações extras ou apagar.
5. Em **Lotes**, crie ou troque de lote.

No botão **•••** ficam: digitar um número, salvar o arquivo no celular, enviar só a lista de números e ver os dados que o bastão mandou.

### Passar para o computador

1. No celular, toque em **Enviar ao computador** e escolha como mandar: Bluetooth, WhatsApp, e-mail ou Drive.
2. No computador, abra o Inventário de Brincos, vá em **Brincos → ••• → Importar de uma planilha…** e escolha o arquivo.

Para receber por Bluetooth no Mac, ligue antes **Ajustes do Sistema → Geral → Compartilhamento → Compartilhamento Bluetooth**.

Pode enviar tudo quantas vezes quiser: o computador não duplica leituras. A importação completa depende da versão do Inventário de Brincos com suporte ao celular. A [seção 6 do documento técnico](docs/DOCUMENTO_TECNICO.md#6-transferência-para-o-computador) explica o que acontece nas versões anteriores.

## Gerar o APK

Com JDK 17 ou mais novo e o SDK do Android 36:

```
./gradlew testDebugUnitTest assembleDebug
```

O APK sai em `app/build/outputs/apk/debug/`.

`app/debug.keystore` é uma chave só de teste. Ela fica no repositório para que uma versão nova atualize a anterior sem desinstalar. Para publicar na Play Store, crie outra chave e guarde-a fora do repositório.
