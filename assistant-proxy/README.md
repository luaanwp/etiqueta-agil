# Servidor opcional para o assistente de IA

O app envia ao seu servidor HTTPS o comando digitado ou transcrito e os valores atuais de produto, preço e subtítulo. O servidor pede à OpenAI uma proposta para esses três campos e devolve a resposta para conferência no celular. O uso do assistente local dispensa este servidor.

## Configuração

1. Instale o Node.js 22 ou superior no servidor que vai receber os comandos.
2. No ambiente desse servidor, defina `OPENAI_API_KEY` com a chave de um projeto da OpenAI. Defina `ETIQUETA_ASSISTANT_TOKEN` com um token próprio. Você pode gerar o token com o comando abaixo.

   ```sh
   node -e "console.log(require('node:crypto').randomBytes(32).toString('base64url'))"
   ```

3. Na pasta raiz do projeto, execute `node assistant-proxy/server.mjs`. O processo escuta em `127.0.0.1:8787`. Você pode ajustar a porta com `ETIQUETA_ASSISTANT_PORT` e o modelo via `ETIQUETA_OPENAI_MODEL`. O padrão é `gpt-5.4-mini`.
4. Configure um proxy reverso no mesmo servidor com um certificado HTTPS aceito pelo Android. Exemplo de `Caddyfile`, usando um domínio que aponta para o seu servidor.

   ```caddyfile
   etiquetas.exemplo.com {
       reverse_proxy /assist 127.0.0.1:8787
   }
   ```

5. No assistente do app, informe a URL completa, como `https://etiquetas.exemplo.com/assist`, e o token que você gerou. A chave OpenAI fica no servidor. O app usa o token na sessão atual. O uso da IA online é cobrado no seu projeto da OpenAI.

## Comando de exemplo

O servidor aceita `POST /assist` com o token em `Authorization: Bearer` e estes campos JSON.

```json
{
  "command": "Altere Cimento R$ 57 para Areia R$ 180",
  "product": "Cimento",
  "price": "R$ 57,00",
  "subtitle": "Por unidade"
}
```

Uma resposta possível seria `{"product":"Areia","price":"R$ 180,00","subtitle":null}`. Cada campo com valor `null` conserva o conteúdo atual. Um subtítulo vazio limpa esse campo. O app mostra a proposta antes de aplicar.

- [Documentação da API de Respostas](https://developers.openai.com/api/reference/resources/responses/methods/create)
- [Documentação de Structured Outputs](https://developers.openai.com/api/docs/guides/structured-outputs)
- [Modelo GPT-5.4 mini](https://developers.openai.com/api/docs/models/gpt-5.4-mini)
- [Proxy reverso com Caddy](https://caddyserver.com/docs/quick-starts/reverse-proxy)
