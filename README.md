# Etiqueta Ágil

Edite uma etiqueta de preço no Android, confira a prévia e envie para a impressora. O mesmo modelo serve para trocar o produto, o preço e o texto extra ao longo do dia.

[Baixar o APK · v0.1.0](https://github.com/luaanwp/etiqueta-agil/releases/tag/v0.1.0) · [Modelo de exemplo](examples/preco-balcao.etiqueta.json) · [Licença MIT](LICENSE)

<img src="docs/etiqueta-editor.png" alt="Editor com prévia, medidas e campos de texto" width="290"> <img src="docs/etiqueta-assistente.png" alt="Assistente revisando a troca de Cimento por Areia" width="290">

## Primeiro uso

1. Instale o APK de demonstração em um celular com **Android 8 ou superior**. A versão publicada usa assinatura de desenvolvimento para facilitar os primeiros testes.
2. Na aba **Etiqueta**, abra o modelo inicial **Preço de balcão**. Entre em **Tamanho e margens** e ajuste as medidas em milímetros à sua bobina. A prévia mostra a composição com produto, preço e texto extra.
3. Altere os campos na tela ou use o **Assistente**. Abra **Impressora** para configurar a conexão. Depois toque em **Imprimir** e revise a quantidade.

### Trocar Cimento por Areia

Na aba **Assistente**, digite o comando abaixo ou fale usando o reconhecimento de voz disponível no Android.

> Agora só altere a etiqueta de Cimento R$57 para Areia R$ 180.

Ao digitar, toque em **Revisar comando**. Ao falar, a transcrição segue direto para a revisão. Confira **Areia** e **R$ 180,00** e toque em **Aplicar à etiqueta**. Nas próximas trocas, basta abrir o mesmo modelo.

Os comandos comuns funcionam com interpretação local, sem chave de API. Para interpretar pedidos mais livres, o app também pode usar o [assistente opcional via OpenAI](assistant-proxy/README.md). Por esse caminho, o comando e os campos atuais de texto seguem para o serviço que você configurar. O processamento do áudio depende do serviço de reconhecimento do aparelho. Se ele estiver indisponível, digite o comando no próprio app.

## Impressoras

| Caminho | Quando usar | Configuração |
| --- | --- | --- |
| **Rede direta** | Térmica ligada à mesma rede do celular com suporte a ZPL ou TSPL por TCP RAW | Informe o IP da impressora, a porta, normalmente `9100`, a linguagem e a resolução. Para TSPL, informe também o intervalo entre etiquetas. |
| **USB OTG** | Celular em modo host com uma térmica que exponha a classe USB de impressora e aceite ZPL ou TSPL | Use um cabo ou adaptador OTG. Escolha a linguagem e a resolução no app e autorize o acesso ao dispositivo quando o Android solicitar. |
| **Impressão do Android** | Impressora que aparece em um serviço de impressão compatível instalado no celular, ou para salvar em PDF | Selecione a impressora e o papel conforme a bobina. O tamanho personalizado depende das opções de mídia oferecidas pelo serviço. |

A **Elgin L42 Pro Full** é um exemplo de modelo com Ethernet, ZPL e resolução de 203 dpi. Confira o manual da sua variante para escolher a linguagem, a conexão e a resolução. A rede direta usa o IP da **impressora**, obtido na configuração de rede ou na página de teste do equipamento. Quando a bobina tiver etiquetas separadas, confira também a calibração do sensor antes da primeira tiragem. [Elgin L42 Pro Full](https://www.elgin.com.br/impressora-termica-eti-l42-pro-full-102-mms-compativel-com-epl-zpl-ppla-pplb/p) · [Exemplos de impressão Android da Elgin](https://elgindevelopercommunity.github.io/group__ma1.html)

Via Bluetooth ou via USB proprietário, use o serviço de impressão Android do fabricante, quando disponível. Na impressão direta, a confirmação do app indica o envio dos dados. Para conferir a posição física, faça uma tiragem de uma etiqueta e compare as margens com a prévia. [USB host no Android](https://developer.android.com/develop/connectivity/usb/host) · [Sistema de impressão Android](https://developer.android.com/training/printing/custom-docs)

## Modelos e arquivos

- Em **Modelos → Novo modelo**, escolha um nome e ajuste as medidas, as quatro margens, os tamanhos do texto, o alinhamento e a borda. Os modelos ficam salvos no aparelho.
- Use **Exportar JSON** para salvar ou compartilhar o modelo atual. Use **Importar JSON** em outro aparelho para adicionar o modelo à biblioteca. Para experimentar, importe [preco-balcao.etiqueta.json](examples/preco-balcao.etiqueta.json).
- Para trazer uma etiqueta existente do BarTender, abra o `.btw` no computador e anote largura, altura e margens. Use a prévia ou uma impressão de referência para montar a versão editável no Etiqueta Ágil e então exporte-a em JSON. O formato importável do app é o `.etiqueta.json`. [Configuração de página no BarTender](https://help.seagullscientific.com/2021/en/Content/HIDD_PAGESETUP.htm) · [Orientação da Seagull sobre conversão de modelos](https://support.seagullsoftware.com/hc/en-us/articles/115014892168-Can-you-open-label-files-created-in-another-label-software-in-BarTender)

## Compilar o projeto

Use o **JDK 17 ou superior** e instale o **Android SDK Platform 35**. Abra o projeto no Android Studio ou configure `ANDROID_HOME` com a localização do SDK.

**Windows (PowerShell)**

```powershell
.\gradlew.bat assembleDebug
```

**Linux ou macOS**

```sh
./gradlew assembleDebug
```

O APK de desenvolvimento é gerado em `app/build/outputs/apk/debug/app-debug.apk`. O código Android fica em [`app/`](app/) e o servidor opcional fica em [`assistant-proxy/`](assistant-proxy/).

Os casos de teste do assistente local estão em [`tests/LabelCommandTest.java`](tests/LabelCommandTest.java). Para verificar o projeto Android, rode o wrapper com `assembleDebug lintDebug`.

A impressão térmica renderiza a etiqueta em monocromia. As rotinas de rede enviam os pixels com os comandos documentados pelos fabricantes. [Comando de imagem ZPL](https://docs.zebra.com/us/en/printers/software/zpl-pg/c-zpl-zpl-commands/r-zpl-gf.html) · [Manual de programação TSPL/TSPL2](https://fs.tscprinters.com/system/files/31-0000001-00_tspl_tspl2_programming_3_0.pdf#page=87)

## Sobre o projeto

Etiqueta Ágil é um projeto de código aberto com um fluxo de edição e impressão semelhante ao do BarTender UltraLite. A interface e o código foram desenvolvidos de forma independente, sem vínculo com a Seagull Software ou com a Elgin. As marcas mencionadas pertencem aos respectivos titulares. [BarTender UltraLite](https://www.bartendersoftware.com/product/on-premises/ultralite)
