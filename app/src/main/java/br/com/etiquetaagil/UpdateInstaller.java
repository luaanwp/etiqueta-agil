package br.com.etiquetaagil;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class UpdateInstaller {
    private UpdateInstaller() {}

    static boolean canInstall(Activity activity) {
        return activity.getPackageManager().canRequestPackageInstalls();
    }

    static void openPermissionSettings(Activity activity, int requestCode) throws IOException {
        Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.fromParts("package", activity.getPackageName(), null));
        try {
            activity.startActivityForResult(settings, requestCode);
        } catch (ActivityNotFoundException | SecurityException error) {
            throw new IOException("O Android não conseguiu abrir a autorização de instalação.", error);
        }
    }

    static void install(Activity activity, File apk, String expectedVersion) throws IOException {
        if (!canInstall(activity)) {
            throw new IOException("Autorize o Etiqueta Ágil a instalar atualizações nas configurações do Android.");
        }
        Intent request = prepareInstallation(activity, apk, expectedVersion);
        try {
            activity.startActivity(request);
        } catch (ActivityNotFoundException | SecurityException error) {
            throw new IOException("O Android não conseguiu abrir o instalador.", error);
        }
    }

    /** May be prepared off the main thread and launched with startActivity after user consent. */
    static Intent prepareInstallation(Context context, File apk, String expectedVersion) throws IOException {
        verify(context, apk, expectedVersion);
        Uri content = UpdateApkProvider.uri(context);
        Intent request = new Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(content, UpdateApkProvider.APK_MIME_TYPE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        request.setClipData(ClipData.newRawUri("Atualização do Etiqueta Ágil", content));

        List<ResolveInfo> installers = context.getPackageManager().queryIntentActivities(request,
                PackageManager.MATCH_DEFAULT_ONLY | PackageManager.MATCH_SYSTEM_ONLY);
        for (ResolveInfo installer : installers) {
            if (installer.activityInfo != null && installer.activityInfo.exported) {
                return request.setClassName(installer.activityInfo.packageName, installer.activityInfo.name);
            }
        }
        throw new IOException("O instalador do Android não está disponível.");
    }

    static void verify(Context context, File apk, String expectedVersion) throws IOException {
        File expectedFile = UpdateApkProvider.apkFile(context);
        if (apk == null || !apk.getCanonicalFile().equals(expectedFile) || !expectedFile.isFile()
                || expectedFile.length() == 0) {
            throw new IOException("O arquivo da atualização não está disponível. Baixe novamente pelo app.");
        }
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageManager manager = context.getPackageManager();
        String packageName = context.getPackageName();
        PackageInfo installed;
        try {
            installed = manager.getPackageInfo(packageName, flags);
        } catch (PackageManager.NameNotFoundException error) {
            throw new IOException("Não foi possível verificar a versão instalada.", error);
        }
        PackageInfo candidate = manager.getPackageArchiveInfo(expectedFile.getPath(), flags);
        if (candidate == null || !packageName.equals(candidate.packageName)) {
            throw new IOException("O arquivo baixado não é uma atualização do Etiqueta Ágil.");
        }
        if (expectedVersion == null || !expectedVersion.equals(candidate.versionName)
                || versionCode(candidate) <= versionCode(installed)) {
            throw new IOException("O arquivo baixado não corresponde à versão nova anunciada.");
        }
        Set<ByteBuffer> trusted = certificateDigests(installed);
        if (trusted.isEmpty() || !trusted.equals(certificateDigests(candidate))) {
            throw new IOException("A assinatura da atualização é diferente da assinatura do app instalado.");
        }
    }

    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    private static Set<ByteBuffer> certificateDigests(PackageInfo info) {
        Signature[] signers;
        if (Build.VERSION.SDK_INT >= 28) {
            signers = info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        } else {
            signers = info.signatures;
        }

        Set<ByteBuffer> digests = new HashSet<>();
        if (signers != null && signers.length > 0) {
            try {
                MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
                for (Signature signer : signers) {
                    digests.add(ByteBuffer.wrap(sha256.digest(signer.toByteArray())));
                }
            } catch (NoSuchAlgorithmException error) {
                throw new IllegalStateException("SHA-256 indisponível.", error);
            }
        }
        return digests;
    }
}
