package br.com.etiquetaagil;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executor;

/** Checks for public releases and hands user-approved updates to the Android installer. */
final class UpdateController {
    static final int INSTALL_PERMISSION_REQUEST = 34;
    private static final long AUTO_CHECK_INTERVAL_MS = 3 * 60 * 60 * 1000L;

    private final Activity activity;
    private final Executor io;
    private final SharedPreferences preferences;
    private final String installedVersion;
    private Button banner;
    private Button checkButton;
    private UpdateClient.Release available;
    private File preparedApk;
    private String preparedVersion;
    private boolean foreground;
    private boolean autoChecked;
    private boolean checking;
    private boolean manualFeedback;
    private boolean downloading;
    private boolean installOnResume;

    UpdateController(Activity activity, Executor io, Bundle state) {
        this.activity = activity;
        this.io = io;
        preferences = activity.getSharedPreferences("app_updates", Activity.MODE_PRIVATE);
        installedVersion = readVersion();
        if (state != null) {
            String savedVersion = state.getString("prepared_update_version");
            File cached = UpdateClient.cachedApk(activity.getCacheDir());
            if (savedVersion != null && !installedVersion.equals(savedVersion) && cached.isFile()) {
                preparedVersion = savedVersion;
                preparedApk = cached;
            }
        }
    }

    String installedVersion() {
        return installedVersion;
    }

    void save(Bundle state) {
        if (preparedVersion != null) state.putString("prepared_update_version", preparedVersion);
    }

    void onResume() {
        foreground = true;
        if (installOnResume) {
            installOnResume = false;
            installPrepared();
        }
        if (autoChecked || preparedApk != null) return;
        autoChecked = true;
        long sinceCurrent = System.currentTimeMillis() - preferences.getLong("last_current_check", 0);
        if (!installedVersion.equals(preferences.getString("last_checked_version", ""))
                || sinceCurrent < 0 || sinceCurrent >= AUTO_CHECK_INTERVAL_MS) check(false);
    }

    void onPause() {
        foreground = false;
    }

    void bindBanner(Button button) {
        banner = button;
        render();
    }

    void bindCheckButton(Button button) {
        checkButton = button;
        render();
    }

    void checkManually() {
        check(true);
    }

    private void check(boolean manually) {
        if (downloading || installedVersion.isEmpty()) return;
        manualFeedback |= manually;
        if (checking) return;
        checking = true;
        render();
        io.execute(() -> {
            try {
                UpdateClient.Release release = UpdateClient.check(installedVersion);
                post(() -> finishCheck(release, null));
            } catch (IOException error) {
                post(() -> finishCheck(null, error));
            }
        });
    }

    private void finishCheck(UpdateClient.Release release, IOException error) {
        checking = false;
        boolean manual = manualFeedback;
        manualFeedback = false;
        if (error == null) {
            available = release;
            if (release == null) {
                preferences.edit().putLong("last_current_check", System.currentTimeMillis())
                        .putString("last_checked_version", installedVersion).apply();
            } else {
                preferences.edit().remove("last_current_check").apply();
            }
        }
        render();
        if (!manual || !foreground) return;
        if (error != null) message("Falha ao verificar atualização", error.getMessage());
        else if (release == null) Toast.makeText(activity, "Você já está na versão mais recente.", Toast.LENGTH_SHORT).show();
        else showOffer();
    }

    void showOffer() {
        if (downloading) return;
        if (preparedApk != null) {
            installPrepared();
            return;
        }
        UpdateClient.Release release = available;
        if (release == null) return;
        new AlertDialog.Builder(activity).setTitle("Atualização disponível")
                .setMessage("A versão " + release.version() + " está pronta para baixar.")
                .setNegativeButton("Agora não", null)
                .setPositiveButton("Baixar e instalar", (dialog, button) -> download(release)).show();
    }

    private void download(UpdateClient.Release release) {
        if (downloading) return;
        downloading = true;
        render();
        io.execute(() -> {
            try {
                File apk = UpdateClient.download(release, activity.getCacheDir());
                UpdateInstaller.verify(activity, apk, release.version());
                post(() -> {
                    downloading = false;
                    preparedApk = apk;
                    preparedVersion = release.version();
                    render();
                    if (foreground) installPrepared();
                });
            } catch (IOException error) {
                post(() -> {
                    downloading = false;
                    render();
                    if (foreground) message("Falha na atualização", error.getMessage());
                });
            }
        });
    }

    void permissionResult() {
        if (preparedApk == null || !UpdateInstaller.canInstall(activity)) return;
        if (foreground) installPrepared();
        else installOnResume = true;
    }

    private void installPrepared() {
        if (preparedApk == null) return;
        if (!UpdateInstaller.canInstall(activity)) {
            new AlertDialog.Builder(activity).setTitle("Permitir instalação")
                    .setMessage("Autorize o Etiqueta Ágil nas configurações do Android. Depois confirme a atualização no instalador.")
                    .setNegativeButton("Agora não", null)
                    .setPositiveButton("Abrir configurações", (dialog, button) -> {
                        try {
                            UpdateInstaller.openPermissionSettings(activity, INSTALL_PERMISSION_REQUEST);
                        } catch (IOException | RuntimeException error) {
                            message("Configurações indisponíveis", "Abra as configurações do Android e confira a permissão de instalação do Etiqueta Ágil.");
                        }
                    }).show();
            return;
        }
        try {
            UpdateInstaller.install(activity, preparedApk, preparedVersion);
        } catch (IOException error) {
            preparedApk = null;
            preparedVersion = null;
            render();
            message("Falha na instalação", error.getMessage());
        }
    }

    private void render() {
        if (banner != null) {
            boolean visible = downloading || preparedVersion != null || available != null;
            banner.setVisibility(visible ? View.VISIBLE : View.GONE);
            banner.setEnabled(!downloading);
            if (downloading) banner.setText(R.string.update_downloading);
            else if (preparedVersion != null) banner.setText(activity.getString(R.string.update_install_version, preparedVersion));
            else if (available != null) banner.setText(activity.getString(R.string.update_available_version, available.version()));
        }
        if (checkButton != null) {
            checkButton.setEnabled(!checking && !downloading && !installedVersion.isEmpty());
            checkButton.setText(checking ? R.string.update_checking : R.string.update_check);
        }
    }

    private String readVersion() {
        try {
            String version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName;
            return version != null ? version : "";
        } catch (PackageManager.NameNotFoundException error) {
            return "";
        }
    }

    private void post(Runnable action) {
        activity.runOnUiThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) action.run();
        });
    }

    private void message(String title, String body) {
        new AlertDialog.Builder(activity).setTitle(title)
                .setMessage(body != null ? body : "Tente novamente em instantes.")
                .setPositiveButton("OK", null).show();
    }
}
