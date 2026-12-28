package br.com.etiquetaagil;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

final class AiLabelAssistant {
    private static final int MAX_RESPONSE_BYTES = 16_384;
    private static final String INVALID_RESPONSE = "O servidor de IA devolveu uma proposta inválida.";

    private AiLabelAssistant() {}

    static Label propose(String endpoint, String accessToken, String command, Label current)
            throws IOException {
        URI server = validateEndpoint(endpoint);
        if (accessToken == null || accessToken.startsWith("sk-")
                || !accessToken.matches("[A-Za-z0-9._~+/=-]{16,1024}")) {
            throw new IllegalArgumentException("Informe o token gerado para o seu servidor de IA.");
        }
        String instruction = command == null ? "" : command.trim();
        if (instruction.isEmpty() || instruction.length() > 1000) {
            throw new IllegalArgumentException("Digite um comando de até 1.000 caracteres.");
        }

        try {
            JSONObject request = new JSONObject()
                    .put("command", instruction)
                    .put("product", current.product)
                    .put("price", current.price)
                    .put("subtitle", current.subtitle);
            byte[] body = request.toString().getBytes(StandardCharsets.UTF_8);
            return parseProposal(send(server, accessToken, body), current);
        } catch (JSONException error) {
            throw new IOException(INVALID_RESPONSE, error);
        }
    }

    private static URI validateEndpoint(String endpoint) {
        try {
            URI server = new URI(endpoint == null ? "" : endpoint.trim());
            if ("https".equalsIgnoreCase(server.getScheme()) && server.getHost() != null
                    && server.getUserInfo() == null && server.getRawQuery() == null
                    && server.getRawFragment() == null && server.getPort() != 0
                    && server.getPort() <= 65535) {
                return server;
            }
        } catch (URISyntaxException ignored) {
            // Use the same message for all invalid endpoints.
        }
        throw new IllegalArgumentException("Informe a URL HTTPS do seu servidor de IA.");
    }

    private static String send(URI server, String accessToken, byte[] body) throws IOException {
        HttpsURLConnection connection = null;
        int status;
        try {
            connection = (HttpsURLConnection) server.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(15000);
            connection.setUseCaches(false);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + accessToken);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            status = connection.getResponseCode();
            if (status == HttpsURLConnection.HTTP_OK) {
                try (InputStream input = connection.getInputStream()) {
                    return readResponse(input);
                }
            }
        } catch (SocketTimeoutException error) {
            throw new IOException("O servidor de IA demorou a responder. Tente novamente.", error);
        } catch (IOException error) {
            if (error instanceof InvalidProposalException) throw error;
            throw new IOException("Falha na comunicação com o servidor de IA. Confira a URL e a conexão.", error);
        } finally {
            if (connection != null) connection.disconnect();
        }
        throw new IOException(messageForStatus(status));
    }

    private static String readResponse(InputStream input) throws IOException {
        ByteArrayOutputStream response = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (response.size() + read > MAX_RESPONSE_BYTES) {
                throw new InvalidProposalException();
            }
            response.write(buffer, 0, read);
        }
        return new String(response.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Label parseProposal(String response, Label current) throws IOException, JSONException {
        JSONTokener reader = new JSONTokener(response);
        Object value = reader.nextValue();
        if (!(value instanceof JSONObject) || reader.nextClean() != 0) {
            throw new InvalidProposalException();
        }
        JSONObject patch = (JSONObject) value;
        if (patch.length() != 3 || !patch.has("product") || !patch.has("price") || !patch.has("subtitle")) {
            throw new InvalidProposalException();
        }

        Label proposed = current.copy();
        proposed.product = proposedText(patch, "product", current.product, 100, false);
        proposed.price = proposedText(patch, "price", current.price, 40, false);
        proposed.subtitle = proposedText(patch, "subtitle", current.subtitle, 100, true);
        proposed.validate();
        return proposed;
    }

    private static String proposedText(JSONObject patch, String field, String original, int limit, boolean allowEmpty)
            throws IOException, JSONException {
        Object value = patch.get(field);
        if (value == JSONObject.NULL) return original;
        if (!(value instanceof String)) throw new InvalidProposalException();
        String text = (String) value;
        if (text.length() > limit) {
            throw new InvalidProposalException();
        }
        for (int index = 0; index < text.length(); index++) {
            char character = text.charAt(index);
            if (Character.isISOControl(character) || character == '\u2028' || character == '\u2029') {
                throw new InvalidProposalException();
            }
        }
        String proposed = text.trim();
        if (!allowEmpty && proposed.isEmpty()) throw new InvalidProposalException();
        return proposed;
    }

    private static String messageForStatus(int status) {
        switch (status) {
            case 401:
            case 403:
                return "O servidor de IA recusou o token de acesso.";
            case 404:
            case 405:
                return "O endereço informado não aceita comandos de etiqueta.";
            case 422:
                return "A IA não conseguiu propor uma alteração para este comando.";
            case 429:
                return "O serviço de IA atingiu o limite de uso. Tente novamente mais tarde.";
            case 504:
                return "A IA demorou a responder. Tente novamente.";
            default:
                return "O servidor de IA não conseguiu concluir o pedido. Confira a URL e tente novamente.";
        }
    }

    private static final class InvalidProposalException extends IOException {
        InvalidProposalException() {
            super(INVALID_RESPONSE);
        }
    }
}
