package br.com.etiquetaagil;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;

/** Finds and verifies official releases. Callers run requests on a worker thread. */
public final class UpdateClient {
    private static final String REPO = "luaanwp/etiqueta-agil";
    private static final String RELEASE_API = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String DOWNLOAD_ROOT = "https://github.com/" + REPO + "/releases/download/";
    private static final String VERSION_COMPONENT = "(?:0|[1-9][0-9]{0,8})";
    private static final Pattern VERSION = Pattern.compile(VERSION_COMPONENT + "\\." + VERSION_COMPONENT + "\\." + VERSION_COMPONENT);
    private static final Pattern SHA256 = Pattern.compile("sha256:[0-9a-fA-F]{64}");
    private static final int MAX_METADATA = 256 * 1024;
    private static final long MAX_APK = 32L * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final int CONNECT_TIMEOUT = 8_000;
    private static final int READ_TIMEOUT = 12_000;

    private UpdateClient() { }

    public static final class Release {
        private final String version;
        private final String notes;
        private final String url;
        private final long size;
        private final byte[] digest;

        private Release(String version, String notes, String url, long size, byte[] digest) {
            this.version = version;
            this.notes = notes;
            this.url = url;
            this.size = size;
            this.digest = digest;
        }

        public String version() { return version; }

        public String notes() { return notes; }
    }

    /** Returns null when there is no newer stable release. */
    public static Release check(String installedVersion) throws IOException {
        if (installedVersion == null || !VERSION.matcher(installedVersion).matches()) {
            throw new IOException("Não foi possível identificar a versão instalada.");
        }
        HttpsURLConnection request = connection(new URL(RELEASE_API), "application/vnd.github+json");
        request.setRequestProperty("X-GitHub-Api-Version", "2026-03-10");
        try {
            int status = request.getResponseCode();
            if (status == 403 || status == 429) {
                throw new IOException("O GitHub limitou as consultas de atualização. Tente mais tarde.");
            }
            if (status != 200) throw new IOException("Não foi possível consultar a versão no GitHub.");
            try (InputStream input = request.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                copy(input, output, null, MAX_METADATA, deadline(25));
                return readRelease(installedVersion, new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8)));
            } catch (JSONException error) {
                throw new IOException("O GitHub retornou dados de versão inválidos.", error);
            }
        } catch (SocketTimeoutException error) {
            throw new IOException("A consulta demorou demais. Verifique a conexão e tente novamente.", error);
        } finally {
            request.disconnect();
        }
    }

    private static Release readRelease(String installedVersion, JSONObject data) throws JSONException, IOException {
        if (data.getBoolean("draft") || data.getBoolean("prerelease")) return null;
        String tag = data.getString("tag_name");
        if (!tag.startsWith("v") || !VERSION.matcher(tag.substring(1)).matches()) return null;
        String version = tag.substring(1);
        if (compareVersions(version, installedVersion) <= 0) return null;

        String fileName = "Etiqueta-Agil-" + version + ".apk";
        String expectedUrl = DOWNLOAD_ROOT + tag + "/" + fileName;
        JSONArray assets = data.getJSONArray("assets");
        for (int index = 0; index < assets.length(); index++) {
            JSONObject asset = assets.getJSONObject(index);
            if (!fileName.equals(asset.optString("name"))) continue;
            long size = asset.getLong("size");
            String digest = asset.optString("digest");
            if (!expectedUrl.equals(asset.optString("browser_download_url"))
                    || !"uploaded".equals(asset.optString("state"))
                    || size <= 0 || size > MAX_APK || !SHA256.matcher(digest).matches()) {
                throw new IOException("O arquivo da atualização não pôde ser verificado.");
            }
            String notes = data.isNull("body") ? "" : data.optString("body").trim();
            if (notes.length() > 2_500) notes = notes.substring(0, 2_500).trim() + "…";
            return new Release(version, notes, expectedUrl, size, decodeDigest(digest.substring(7)));
        }
        throw new IOException("A versão nova ainda não tem um APK disponível para baixar.");
    }

    private static int compareVersions(String left, String right) {
        String[] first = left.split("\\.");
        String[] second = right.split("\\.");
        for (int index = 0; index < first.length; index++) {
            int comparison = Integer.compare(Integer.parseInt(first[index]), Integer.parseInt(second[index]));
            if (comparison != 0) return comparison;
        }
        return 0;
    }

    /** Reuses a verified APK or downloads and verifies a new one before replacing it. */
    public static File download(Release release, File cacheDir) throws IOException {
        Path destination = cachedApk(cacheDir).toPath();
        Path directory = destination.getParent();
        Files.createDirectories(directory);
        if (cachedApkMatches(destination, release)) return destination.toFile();

        Path temporary = Files.createTempFile(directory, "download-", ".tmp");
        try {
            downloadToFile(release, temporary);
            Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return destination.toFile();
        } catch (SocketTimeoutException error) {
            throw new IOException("O download demorou demais. Verifique a conexão e tente novamente.", error);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /** Returns the private cache location without asserting whether it contains a verified APK. */
    public static File cachedApk(File cacheDir) {
        return new File(cacheDir, "updates/etiqueta-agil.apk");
    }

    private static boolean cachedApkMatches(Path destination, Release release) throws IOException {
        if (!Files.isRegularFile(destination) || Files.size(destination) != release.size) return false;
        MessageDigest digest = sha256();
        try (InputStream input = Files.newInputStream(destination)) {
            long count = copy(input, null, digest, release.size, deadline(15));
            return count == release.size && MessageDigest.isEqual(digest.digest(), release.digest);
        }
    }

    private static void downloadToFile(Release release, Path target) throws IOException {
        URL current = new URL(release.url);
        long end = deadline(120);
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            checkDeadline(end);
            HttpsURLConnection request = connection(current, "application/octet-stream");
            try {
                int status = request.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    current = redirectedUrl(current, request.getHeaderField("Location"), release.url);
                    continue;
                }
                if (status != 200) throw new IOException("O GitHub não conseguiu enviar o APK desta versão.");
                long contentLength = request.getContentLengthLong();
                if (contentLength >= 0 && contentLength != release.size) {
                    throw new IOException("O tamanho do APK não corresponde à atualização publicada.");
                }
                MessageDigest digest = sha256();
                try (InputStream input = request.getInputStream(); FileOutputStream output = new FileOutputStream(target.toFile())) {
                    long count = copy(input, output, digest, release.size, end);
                    if (count != release.size || !MessageDigest.isEqual(digest.digest(), release.digest)) {
                        throw new IOException("O APK baixado não corresponde à atualização publicada.");
                    }
                    output.getFD().sync();
                    return;
                }
            } finally {
                request.disconnect();
            }
        }
        throw new IOException("O GitHub não forneceu um endereço final para baixar o APK.");
    }

    private static URL redirectedUrl(URL current, String location, String original) throws IOException {
        if (location == null || location.isEmpty()) throw new IOException("O GitHub não informou o endereço do APK.");
        URL next = new URL(current, location);
        if (!"https".equalsIgnoreCase(next.getProtocol()) || next.getUserInfo() != null
                || next.getRef() != null || next.getPort() != -1 && next.getPort() != 443
                || !trustedHost(next, original)) {
            throw new IOException("O download foi redirecionado para um endereço desconhecido.");
        }
        return next;
    }

    private static boolean trustedHost(URL url, String original) {
        return url.toExternalForm().equals(original)
                || "release-assets.githubusercontent.com".equalsIgnoreCase(url.getHost())
                || "objects.githubusercontent.com".equalsIgnoreCase(url.getHost());
    }

    private static HttpsURLConnection connection(URL url, String accept) throws IOException {
        HttpsURLConnection request = (HttpsURLConnection) url.openConnection();
        request.setConnectTimeout(CONNECT_TIMEOUT);
        request.setReadTimeout(READ_TIMEOUT);
        request.setUseCaches(false);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("Accept", accept);
        request.setRequestProperty("Accept-Encoding", "identity");
        request.setRequestProperty("User-Agent", "Etiqueta-Agil-Android");
        return request;
    }

    private static long copy(InputStream input, OutputStream output, MessageDigest digest, long limit, long deadline)
            throws IOException {
        byte[] buffer = new byte[16 * 1024];
        long count = 0;
        while (true) {
            checkDeadline(deadline);
            int read = input.read(buffer);
            if (read == -1) return count;
            count += read;
            if (count > limit) throw new IOException("A resposta excedeu o tamanho esperado da atualização.");
            if (output != null) output.write(buffer, 0, read);
            if (digest != null) digest.update(buffer, 0, read);
        }
    }

    private static long deadline(int seconds) {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }

    private static void checkDeadline(long end) throws SocketTimeoutException {
        if (System.nanoTime() - end >= 0) throw new SocketTimeoutException();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] decodeDigest(String hex) {
        byte[] digest = new byte[32];
        for (int index = 0; index < digest.length; index++) {
            digest[index] = (byte) ((Character.digit(hex.charAt(2 * index), 16) << 4)
                    | Character.digit(hex.charAt(2 * index + 1), 16));
        }
        return digest;
    }
}
