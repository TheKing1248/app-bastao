# Bastão

Aplicativo Android que é a extensão de campo do [Inventário de Brincos](https://github.com/TheKing1248/inventario-brincos), o programa do computador. Lê os chips com o bastão, confere cada número, **conta o rebanho no curral** e leva tudo de volta para o computador.

![Telas do aplicativo](docs/imagens/telas.png)

**Versão atual: 0.7.** A versão 0.5 já leu brincos com o bastão de verdade, num celular realme. Ainda falta testar a contagem e a troca de dados com o computador fora da simulação.

| Documento | Conteúdo |
|---|---|
| Este README | O que é, como usar e como gerar o APK |
| [Documento técnico](docs/DOCUMENTO_TECNICO.md) | Como funciona por dentro e por quê: bastão, código de verificação, banco, arquivo de transferência, limites |
| [Versões](VERSOES.md) | O que mudou em cada versão |

## O que faz

- Conecta ao bastão por Bluetooth e reconecta sozinho.
- A cada conexão, **acerta a hora do bastão** pela do celular e mostra a **bateria** dele. Para acertar na hora que quiser e ver o resultado: **••• → Acertar data e hora do bastão**.
- Mostra e guarda a **temperatura** do animal, quando o chip mede.
- Confere o **código de verificação** de cada leitura e recusa as que chegaram com erro.
- Guarda cada chip uma vez por lote, com data e hora.
- Aceita **informações extras** por chip: número visual, descrição, local ou pasto e observação.
- **Recebe o rebanho do computador** e mostra de quem é cada chip lido: brinco, categoria, fazenda e lote.
- **Conta o rebanho** por fazenda ou lote, com as mesmas regras do programa do computador, e mostra quem falta.
- **Envia tudo ao computador** num arquivo: leituras, informações extras e contagens.
- **Confere todo arquivo trocado com o computador.** Se um byte mudar no caminho, o arquivo é recusado, e nada muda.
- Usa as mesmas cores, letra e frases do programa do computador.
- Funciona sem internet.

## Como usar

1. Instale o APK da pasta [apk](apk/), que tem sempre a versão atual, e autorize a instalação de fora da Play Store.
2. Deixe o bastão no modo **BLE** e ligado. Toque em **Conectar** e escolha o bastão na lista. Não precisa parear. Até o Android 11, a localização do celular precisa estar ligada para a busca funcionar.
3. Leia os chips. O painel mostra o resultado:

| Cor | Significado |
|---|---|
| Verde | Gravado |
| Amarelo | Já está neste lote |
| Vermelho | Leitura com erro; leia de novo |

O chip que mede temperatura mostra o valor no painel e na lista, junto com o número.

4. Toque no painel ou em uma leitura da lista para preencher as informações extras ou apagar.
5. Em **Lotes**, crie ou troque de lote.

No botão **•••** fica o que se usa menos: digitar um número, procurar um animal, receber o rebanho, salvar o arquivo no celular, enviar planilha ou lista de números e ver os dados que o bastão mandou.

### Trazer o rebanho do computador

1. No computador, clique no **ícone do celular**, no alto, e em **Levar o rebanho**. Mande o arquivo para o celular por WhatsApp, e-mail ou Drive.
2. No celular, toque em **Contagem → Receber do computador** e escolha o arquivo. A tela verde diz que o arquivo foi conferido. A vermelha diz que ele foi recusado, e o rebanho anterior continua. Um rebanho novo substitui o anterior.

### Contar o rebanho

1. Em **Contagem**, toque em **Nova contagem** e escolha a fazenda e, se quiser, o lote.
2. Passe o bastão. O contador mostra quantos já passaram e quantos faltam.

| Cor | Significado |
|---|---|
| Verde | Contado |
| Amarelo | Já foi contado, ou é de outro lote ou fazenda |
| Vermelho | Leitura com erro, chip sem animal cadastrado, ou o animal consta como vendido, morto ou desaparecido |

3. Animal sem chip: toque em **Digitar** e informe o brinco numerado ou a marca de fogo. Ou abra **Faltam** e toque no animal.
4. Leitura por engano: toque nela na lista para tirar.
5. Toque em **Finalizar**. O app guarda a lista de quem faltou e oferece o envio ao computador.

### Passar para o computador

1. No celular, toque em **Enviar ao computador** e escolha como mandar: Bluetooth, WhatsApp, e-mail ou Drive.
2. No computador, abra o Inventário de Brincos, clique no **ícone do celular** e em **Trazer do celular**.

Para receber por Bluetooth no Mac, ligue antes **Ajustes do Sistema → Geral → Compartilhamento → Compartilhamento Bluetooth**.

Pode enviar tudo quantas vezes quiser: o computador não duplica leituras nem contagens. **Atualize os dois programas juntos:** o app 0.7 só troca arquivos com o Inventário de Brincos a partir do [PR 5](https://github.com/TheKing1248/inventario-brincos/pull/5). Com uma versão diferente, o arquivo é recusado com aviso, e os dados continuam onde estavam.

## Gerar o APK

Com JDK 17 ou mais novo e o SDK do Android 36:

```
./gradlew testDebugUnitTest assembleDebug
```

O APK sai em `app/build/outputs/apk/debug/`.

`app/debug.keystore` é uma chave só de teste. Ela fica no repositório para que uma versão nova atualize a anterior sem desinstalar. Para publicar na Play Store, crie outra chave e guarde-a fora do repositório.
