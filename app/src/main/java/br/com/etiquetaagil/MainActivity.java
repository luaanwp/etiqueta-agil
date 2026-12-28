package br.com.etiquetaagil;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.usb.UsbDevice;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class MainActivity extends Activity {
    private static final int INK = 0xFF1D2622;
    private static final int PAPER = 0xFFF7F2EA;
    private static final int WHITE = 0xFFFFFDF8;
    private static final int MUTED = 0xFF515D54;
    private static final int LINE = 0xFFD8D8CC;
    private static final int GREEN = 0xFFDFE7D9;
    private static final int ORANGE = 0xFFF9AA78;
    private static final int RED = 0xFF983516;
    private static final int EDITOR = 0, ASSISTANT = 1, MODELS = 2;
    private static final int IMPORT = 30, EXPORT = 31, RECORD = 32, FOOTER_IMAGE = 33;
    private static final int MAX_MODEL_BYTES = 160 * 1024;
    private static final Locale PT = Locale.forLanguageTag("pt-BR");
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private LabelLibrary library;
    private UpdateController updates;
    private SharedPreferences printerPreferences;
    private Label draft;
    private boolean dirty;
    private int tab;
    private LinearLayout page;
    private boolean sending;
    private BroadcastReceiver usbPermissionReceiver;
    private PrinterDiscovery activeDiscovery;
    private Consumer<Uri> footerImageResult;
    private String exportJson;
    private String command = "";
    private String aiEndpoint = "", aiToken = "";
    private Label proposed;
    private int assistantRequest;
    private boolean requestingAi;
    private String assistantError = "";
    private SpeechRecognizer speech;
    private EditText commandField;
    private TextView voiceStatus;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        library = new LabelLibrary(this);
        updates = new UpdateController(this, io, state);
        printerPreferences = getSharedPreferences("printer", MODE_PRIVATE);
        draft = library.current();
        if (state != null) {
            tab = state.getInt("tab", EDITOR);
            command = state.getString("command", "");
            exportJson = state.getString("exportJson");
            try {
                if (state.containsKey("draft")) {
                    draft = LabelLibrary.decode(new JSONObject(state.getString("draft", "{}")));
                    dirty = true;
                }
                if (state.containsKey("proposal")) proposed = LabelLibrary.decode(new JSONObject(state.getString("proposal", "{}")));
            } catch (JSONException | IllegalArgumentException ignored) { }
        }
        show(tab);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        updates.save(out);
        out.putInt("tab", tab);
        out.putString("command", command);
        out.putString("exportJson", exportJson);
        try {
            if (dirty) out.putString("draft", LabelLibrary.encode(draft).toString());
            if (proposed != null) out.putString("proposal", LabelLibrary.encode(proposed).toString());
        } catch (JSONException | IllegalArgumentException ignored) { }
    }

    @Override protected void onDestroy() {
        stopVoice();
        clearUsbPermissionReceiver();
        if (activeDiscovery != null) activeDiscovery.close();
        io.shutdown();
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        updates.onResume();
    }

    @Override protected void onPause() {
        updates.onPause();
        super.onPause();
    }

    private void show(int destination) {
        stopVoice();
        tab = destination;
        commandField = null;
        voiceStatus = null;
        LinearLayout root = column();
        root.setBackgroundColor(INK);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                int bottom = Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom);
                view.setPadding(bars.left, bars.top, bars.right, bottom);
                return insets;
            });
        }
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) root.post(() -> {
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(0,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        });

        LinearLayout header = row();
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(8), dp(16), dp(12));
        TextView mark = text("✦", 21, INK, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(shape(ORANGE, 12, 0));
        mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(mark, new LinearLayout.LayoutParams(dp(38), dp(38)));
        TextView brand = text("Etiqueta Ágil", 22, WHITE, true);
        brand.setPadding(dp(11), 0, 0, 0);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        Button printer = button("Impressora", false, this::showPrinterSettings);
        printer.setTextColor(WHITE);
        printer.setBackground(touch(0xFF34423A, 12, 0, 0x30FFFFFF));
        header.addView(printer, new LinearLayout.LayoutParams(-2, dp(42)));
        root.addView(header);

        LinearLayout navigation = row();
        navigation.setPadding(dp(14), 0, dp(14), dp(11));
        String[] titles = {"Etiqueta", "Assistente", "Modelos"};
        for (int index = 0; index < titles.length; index++) {
            final int next = index;
            Button item = button(titles[index], false, () -> {
                if (tab != next) {
                    hideKeyboard();
                    show(next);
                }
            });
            item.setTextColor(index == tab ? INK : WHITE);
            item.setBackground(touch(index == tab ? ORANGE : INK, 10, 0, 0x22000000));
            item.setSelected(index == tab);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, dp(43), 1);
            slot.setMargins(dp(3), 0, dp(3), 0);
            navigation.addView(item, slot);
        }
        root.addView(navigation);
        Button updateBanner = button("", false, updates::showOffer);
        updateBanner.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        updateBanner.setBackground(touch(ORANGE, 10, 0, 0x22000000));
        LinearLayout.LayoutParams updateSlot = new LinearLayout.LayoutParams(-1, dp(44));
        updateSlot.setMargins(dp(18), 0, dp(18), dp(10));
        root.addView(updateBanner, updateSlot);
        updates.bindBanner(updateBanner);
        updates.bindCheckButton(null);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(PAPER);
        scroll.setClipToPadding(false);
        page = column();
        page.setFocusableInTouchMode(true);
        page.setPadding(dp(18), dp(17), dp(18), dp(20));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (tab == EDITOR) showEditor();
        else if (tab == ASSISTANT) showAssistant();
        else showModels();

        if (tab == EDITOR) {
            LinearLayout footer = row();
            footer.setBackgroundColor(WHITE);
            footer.setPadding(dp(18), dp(9), dp(18), dp(10));
            Button save = button("Salvar", false, () -> {
                if (saveDraft()) notice("Etiqueta salva.");
            });
            Button print = button(sending ? "Enviando…" : "Imprimir", true, this::showPrint);
            print.setEnabled(!sending);
            LinearLayout.LayoutParams saveSlot = new LinearLayout.LayoutParams(0, dp(49), 1);
            saveSlot.rightMargin = dp(9);
            footer.addView(save, saveSlot);
            footer.addView(print, new LinearLayout.LayoutParams(0, dp(49), 1.7f));
            root.addView(footer);
        }
        page.requestFocus();
        root.requestApplyInsets();
    }

    private void showEditor() {
        heading(page, draft.name, "Edite o conteúdo e confira a etiqueta antes de imprimir.");
        addPreview(page, draft);
        LinearLayout fields = card(page);
        fields.addView(text("Conteúdo", 19, INK, true));
        LabelPreview preview = (LabelPreview) page.findViewWithTag("label_preview");
        EditText product = field(fields, "Produto", draft.product, 100,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE, value -> {
            draft.product = value;
            onDraftChange(preview);
        });
        product.setMaxLines(3);
        field(fields, "Preço", draft.price, 40, InputType.TYPE_CLASS_TEXT, value -> {
            draft.price = value;
            onDraftChange(preview);
        });
        field(fields, "Texto extra (opcional)", draft.subtitle, 100, InputType.TYPE_CLASS_TEXT, value -> {
            draft.subtitle = value;
            onDraftChange(preview);
        });
        actionPair(fields, "Tamanho e margens", () -> showGeometry(false, draft.copy()),
                "Rodapé e logo", () -> showFooterSettings(draft.copy()));
    }

    private void onDraftChange(LabelPreview preview) {
        dirty = true;
        proposed = null;
        preview.setLabel(draft);
    }

    private boolean saveDraft() {
        try {
            draft.validate();
            library.update(draft);
            dirty = false;
            return true;
        } catch (IllegalArgumentException exception) {
            message("Revise os campos", exception.getMessage());
            return false;
        }
    }

    private void addPreview(LinearLayout outer, Label label) {
        LinearLayout area = card(outer);
        LinearLayout title = row();
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.addView(text("Prévia", 17, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView dimensions = text(dimensions(label), 13, MUTED, true);
        dimensions.setTag("preview_dimensions");
        dimensions.setPadding(dp(10), dp(5), dp(10), dp(5));
        dimensions.setBackground(shape(GREEN, 9, 0));
        title.addView(dimensions);
        area.addView(title);
        LabelPreview preview = new LabelPreview(this);
        preview.setLabel(label);
        preview.setTag("label_preview");
        preview.setBackground(shape(0xFFEAEDE3, 12, 0));
        LinearLayout.LayoutParams previewSlot = new LinearLayout.LayoutParams(-1, dp(186));
        previewSlot.topMargin = dp(10);
        area.addView(preview, previewSlot);
        TextView caption = text("O tracejado indica as margens.", 12, MUTED, false);
        caption.setPadding(0, dp(8), 0, 0);
        area.addView(caption);
    }

    private void showModels() {
        heading(page, "Modelos", "Escolha um modelo salvo ou configure uma nova etiqueta.");
        action(page, "Novo modelo", true, () -> new AlertDialog.Builder(this)
                .setTitle("Novo modelo")
                .setItems(new String[]{"Começar em branco", "Copiar etiqueta atual"}, (dialog, choice) -> {
                    Label next = choice == 0 ? new Label() : draft.copy();
                    next.name = choice == 0 ? "Novo modelo" : "Cópia de " + draft.name;
                    if (next.name.length() > 60) next.name = next.name.substring(0, 60);
                    if (choice == 0) {
                        next.product = "";
                        next.price = "";
                    }
                    beforeSwitch(() -> showGeometry(true, next));
                }).setNegativeButton("Cancelar", null).show());
        LinearLayout transfer = card(page);
        transfer.addView(text("Arquivos de modelo", 18, INK, true));
        actionPair(transfer, "Importar JSON", this::chooseImport, "Exportar JSON", this::chooseExport);
        for (Map.Entry<String, Label> item : library.models.entrySet()) {
            String id = item.getKey();
            Label model = item.getValue();
            boolean current = id.equals(library.activeId);
            LinearLayout slot = card(page);
            slot.addView(text(model.name, 19, INK, true));
            slot.addView(text(dimensions(model) + (current ? "  ·  Em uso" : ""), 14, MUTED, false));
            Runnable open = () -> {
                if (current) show(EDITOR);
                else beforeSwitch(() -> {
                    library.select(id);
                    useCurrent();
                });
            };
            if (library.models.size() > 1) {
                actionPair(slot, "Abrir", open, "Excluir", () -> new AlertDialog.Builder(this)
                        .setTitle("Excluir modelo?").setMessage(model.name)
                        .setNegativeButton("Cancelar", null).setPositiveButton("Excluir", (dialog, which) -> {
                            library.remove(id);
                            if (current) {
                                draft = library.current();
                                dirty = false;
                                proposed = null;
                            }
                            show(MODELS);
                        }).show());
            } else action(slot, "Abrir", false, open);
        }
        LinearLayout appInfo = card(page);
        appInfo.addView(text("Aplicativo", 18, INK, true));
        appInfo.addView(text(getString(R.string.update_installed_version, updates.installedVersion()), 14, MUTED, false));
        Button checkUpdate = button(getString(R.string.update_check), false, updates::checkManually);
        LinearLayout.LayoutParams updateSlot = new LinearLayout.LayoutParams(-1, dp(46));
        updateSlot.topMargin = dp(10);
        appInfo.addView(checkUpdate, updateSlot);
        updates.bindCheckButton(checkUpdate);
    }

    private void beforeSwitch(Runnable next) {
        if (!dirty) {
            next.run();
            return;
        }
        new AlertDialog.Builder(this).setTitle("Alterações pendentes")
                .setMessage("Salve as alterações da etiqueta atual antes de trocar de modelo.")
                .setNegativeButton("Cancelar", null)
                .setNeutralButton("Descartar", (dialog, which) -> next.run())
                .setPositiveButton("Salvar", (dialog, which) -> { if (saveDraft()) next.run(); }).show();
    }

    private void useCurrent() {
        draft = library.current();
        dirty = false;
        proposed = null;
        assistantError = "";
        show(EDITOR);
    }

    private void showAssistant() {
        heading(page, "Assistente", "Diga o que quer mudar na etiqueta aberta.");
        LinearLayout input = card(page);
        input.addView(text("Modelo em edição", 13, MUTED, true));
        input.addView(text(draft.name, 19, INK, true));
        input.addView(text(draft.product + (draft.price.isEmpty() ? "" : "  ·  " + draft.price), 14, MUTED, false));
        commandField = field(input, "Comando", command, 600,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, value -> {
                    command = value;
                    if (proposed != null) {
                        proposed = null;
                        View review = page.findViewWithTag("assistant_review");
                        if (review != null) review.setVisibility(View.GONE);
                    }
                });
        commandField.setHint("Troque o produto para Areia e o preço para R$ 180");
        commandField.setMinLines(2);
        commandField.setGravity(Gravity.TOP | Gravity.START);
        actionPair(input, "Falar", this::requestVoice, "Revisar comando", this::reviewLocal);
        voiceStatus = text("", 13, MUTED, false);
        voiceStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        input.addView(voiceStatus);

        if (!assistantError.isEmpty()) {
            TextView error = text(assistantError, 14, RED, true);
            error.setPadding(0, dp(9), 0, dp(4));
            error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            input.addView(error);
        }
        if (proposed != null) {
            LinearLayout review = card(page);
            review.setTag("assistant_review");
            review.addView(text("Alterações propostas", 19, INK, true));
            diff(review, "Produto", draft.product, proposed.product);
            diff(review, "Preço", draft.price, proposed.price);
            diff(review, "Texto extra", draft.subtitle, proposed.subtitle);
            addPreview(review, proposed);
            action(review, "Aplicar à etiqueta", true, () -> {
                if (proposed == null) return;
                library.update(proposed);
                useCurrent();
            });
        }
        LinearLayout cloud = card(page);
        cloud.addView(text("IA online", 18, INK, true));
        cloud.addView(text("Opcional. Use seu próprio servidor para interpretar comandos mais livres.", 14, MUTED, false));
        if (aiEndpoint.isEmpty()) action(cloud, "Configurar IA", false, this::showAiSettings);
        else actionPair(cloud, requestingAi ? "Consultando…" : "Consultar IA", this::reviewOnline,
                "Configurar IA", this::showAiSettings);
    }

    private void diff(LinearLayout form, String title, String oldValue, String newValue) {
        if (oldValue.equals(newValue)) return;
        TextView difference = text(title + "\n" + displayValue(oldValue) + "  →  " + displayValue(newValue), 15, INK, false);
        difference.setPadding(0, dp(10), 0, dp(4));
        form.addView(difference);
    }

    private String displayValue(String value) {
        return value.isEmpty() ? "Vazio" : value;
    }

    private void reviewLocal() {
        hideKeyboard();
        assistantRequest++;
        requestingAi = false;
        try {
            proposed = LabelCommand.propose(command, draft).label;
            assistantError = "";
        } catch (IllegalArgumentException error) {
            proposed = null;
            assistantError = error.getMessage();
        }
        show(ASSISTANT);
        revealReview();
    }

    private void showAiSettings() {
        LinearLayout form = dialogForm();
        form.addView(text("O servidor recebe o comando e os campos de conteúdo. Use o token do seu servidor e mantenha a chave da OpenAI nele.", 14, MUTED, false));
        EditText endpoint = field(form, "Endereço HTTPS", aiEndpoint, 512,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, null);
        endpoint.setHint("https://servidor.exemplo/assist");
        EditText token = field(form, "Token do servidor (só nesta sessão)", aiToken, 512,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, null);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Configurar IA online").setView(form)
                .setNegativeButton("Cancelar", null).setNeutralButton("Desativar", (box, which) -> {
                    aiEndpoint = "";
                    aiToken = "";
                    requestingAi = false;
                    assistantRequest++;
                    show(ASSISTANT);
                }).setPositiveButton("Ativar", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Uri uri = Uri.parse(value(endpoint));
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null) {
                endpoint.setError("Informe um endereço HTTPS válido.");
                return;
            }
            if (value(token).length() < 16) {
                token.setError("Informe um token de servidor com 16 caracteres ou mais.");
                return;
            }
            aiEndpoint = value(endpoint);
            aiToken = value(token);
            requestingAi = false;
            assistantRequest++;
            dialog.dismiss();
            show(ASSISTANT);
        });
    }

    private void reviewOnline() {
        if (requestingAi) return;
        if (command.trim().isEmpty()) {
            commandField.setError("Digite ou fale um comando.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Consultar IA online?")
                .setMessage("O comando e os campos produto, preço e texto extra serão enviados ao servidor configurado.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Consultar", (box, which) -> sendAiRequest()).show();
    }

    private void sendAiRequest() {
        hideKeyboard();
        requestingAi = true;
        proposed = null;
        assistantError = "";
        int request = ++assistantRequest;
        String endpoint = aiEndpoint, token = aiToken, submitted = command, active = library.activeId;
        Label current = draft.copy();
        show(ASSISTANT);
        io.execute(() -> {
            Label patch = null;
            String error = "";
            try {
                Label result = AiLabelAssistant.propose(endpoint, token, submitted, current);
                if (sameContent(result, current)) error = "O comando não propôs alterações nos campos da etiqueta.";
                else patch = result;
            } catch (IOException | IllegalArgumentException exception) {
                error = exception.getMessage() == null ? "Falha ao consultar o servidor." : exception.getMessage();
            }
            Label result = patch;
            String failure = error;
            returnToUi(() -> {
                if (request != assistantRequest) return;
                requestingAi = false;
                if (!active.equals(library.activeId) || !sameContent(current, draft) || !submitted.equals(command)
                        || tab != ASSISTANT) return;
                assistantError = failure;
                if (result != null) {
                    proposed = draft.copy();
                    proposed.product = result.product;
                    proposed.price = result.price;
                    proposed.subtitle = result.subtitle;
                }
                show(ASSISTANT);
                revealReview();
            });
        });
    }

    private boolean sameContent(Label first, Label second) {
        return first.product.equals(second.product) && first.price.equals(second.price)
                && first.subtitle.equals(second.subtitle);
    }

    private void revealReview() {
        View review = page.findViewWithTag("assistant_review");
        if (review != null && page.getParent() instanceof ScrollView scroll) {
            scroll.post(() -> scroll.smoothScrollTo(0, review.getTop() - dp(10)));
        }
    }

    private void requestVoice() {
        if (speech != null) {
            speech.stopListening();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, RECORD);
        } else startVoice(false);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != RECORD || tab != ASSISTANT) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startVoice(false);
        else voiceStatus.setText("Sem acesso ao microfone. Você pode digitar o comando.");
    }

    private void startVoice(boolean systemApproved) {
        boolean local = !systemApproved && Build.VERSION.SDK_INT >= 31
                && SpeechRecognizer.isOnDeviceRecognitionAvailable(this);
        if (!local && !SpeechRecognizer.isRecognitionAvailable(this)) {
            voiceStatus.setText("Reconhecimento de voz indisponível neste aparelho. Digite o comando.");
            return;
        }
        if (!local && !systemApproved) {
            offerSystemVoice();
            return;
        }
        try {
            speech = local ? SpeechRecognizer.createOnDeviceSpeechRecognizer(this) : SpeechRecognizer.createSpeechRecognizer(this);
            SpeechRecognizer recognizer = speech;
            speech.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {
                    if (speech == recognizer) voiceStatus.setText("Ouvindo em português…");
                }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rmsdB) { }
                @Override public void onBufferReceived(byte[] buffer) { }
                @Override public void onEndOfSpeech() {
                    if (speech == recognizer) voiceStatus.setText("Transcrevendo…");
                }
                @Override public void onPartialResults(Bundle results) { }
                @Override public void onEvent(int eventType, Bundle params) { }
                @Override public void onError(int error) {
                    if (speech != recognizer) return;
                    stopVoice();
                    if (voiceStatus != null) voiceStatus.setText("Não consegui transcrever. Tente de novo ou digite o comando.");
                    if (local && SpeechRecognizer.isRecognitionAvailable(MainActivity.this)
                            && (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                            || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                            || error == SpeechRecognizer.ERROR_CLIENT)) offerSystemVoice();
                }
                @Override public void onResults(Bundle results) {
                    if (speech != recognizer) return;
                    ArrayList<String> phrases = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    stopVoice();
                    if (commandField == null || phrases == null || phrases.isEmpty()) return;
                    commandField.setText(phrases.get(0));
                    reviewLocal();
                }
            });
            Intent request = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR").putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            voiceStatus.setText("Abrindo microfone…");
            speech.startListening(request);
        } catch (RuntimeException error) {
            stopVoice();
            voiceStatus.setText("O serviço de voz está indisponível. Digite o comando.");
        }
    }

    private void offerSystemVoice() {
        new AlertDialog.Builder(this).setTitle("Usar a voz do Android?")
                .setMessage("O serviço de reconhecimento do aparelho pode enviar o áudio ao provedor de voz.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Usar microfone", (dialog, which) -> startVoice(true)).show();
    }

    private void stopVoice() {
        if (speech == null) return;
        SpeechRecognizer previous = speech;
        speech = null;
        previous.destroy();
    }

    private void showGeometry(boolean creating, Label layout) {
        LinearLayout form = dialogForm();
        addPreview(form, layout);
        LabelPreview preview = (LabelPreview) form.findViewWithTag("label_preview");
        EditText name = field(form, "Nome do modelo", layout.name, 60, InputType.TYPE_CLASS_TEXT, null);
        int decimal = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL;
        EditText width = field(form, "Largura (mm)", numbers(layout.widthMm), 9, decimal, null);
        EditText height = field(form, "Altura (mm)", numbers(layout.heightMm), 9, decimal, null);
        EditText left = field(form, "Margem esquerda (mm)", numbers(layout.marginLeftMm), 9, decimal, null);
        EditText right = field(form, "Margem direita (mm)", numbers(layout.marginRightMm), 9, decimal, null);
        EditText top = field(form, "Margem superior (mm)", numbers(layout.marginTopMm), 9, decimal, null);
        EditText bottom = field(form, "Margem inferior (mm)", numbers(layout.marginBottomMm), 9, decimal, null);
        EditText product = field(form, "Fonte do produto (mm)", numbers(layout.productSizeMm), 9, decimal, null);
        EditText price = field(form, "Fonte do preço (mm)", numbers(layout.priceSizeMm), 9, decimal, null);
        EditText subtitle = field(form, "Fonte do texto extra (mm)", numbers(layout.subtitleSizeMm), 9, decimal, null);
        EditText corner = field(form, "Raio dos cantos (mm)", numbers(layout.cornerRadiusMm), 9, decimal, null);
        EditText gap = field(form, "Espaço entre textos (mm)", numbers(layout.contentGapMm), 9, decimal, null);
        Spinner typography = spinner(form, "Estilo do texto", new String[]{"Compacto", "Preço em destaque"},
                "retail".equals(layout.typeStyle) ? 1 : 0);
        String[] alignments = {"left", "center", "right"};
        int selected = "left".equals(layout.alignment) ? 0 : ("right".equals(layout.alignment) ? 2 : 1);
        Spinner alignment = spinner(form, "Alinhamento", new String[]{"À esquerda", "Centralizado", "À direita"}, selected);
        CheckBox border = new CheckBox(this);
        border.setText("Imprimir borda na área útil");
        border.setTextColor(INK);
        border.setChecked(layout.border);
        form.addView(border);
        TextView validation = text("", 14, RED, true);
        form.addView(validation);
        Runnable read = () -> {
            layout.name = value(name);
            layout.widthMm = decimalValue(width);
            layout.heightMm = decimalValue(height);
            layout.marginLeftMm = decimalValue(left);
            layout.marginRightMm = decimalValue(right);
            layout.marginTopMm = decimalValue(top);
            layout.marginBottomMm = decimalValue(bottom);
            layout.productSizeMm = decimalValue(product);
            layout.priceSizeMm = decimalValue(price);
            layout.subtitleSizeMm = decimalValue(subtitle);
            layout.cornerRadiusMm = decimalValue(corner);
            layout.contentGapMm = decimalValue(gap);
            layout.typeStyle = typography.getSelectedItemPosition() == 1 ? "retail" : "condensed";
            layout.alignment = alignments[alignment.getSelectedItemPosition()];
            layout.border = border.isChecked();
            layout.validate();
        };
        Runnable refresh = () -> {
            try {
                read.run();
                validation.setText("");
                preview.setLabel(layout);
                TextView dimensions = form.findViewWithTag("preview_dimensions");
                if (dimensions != null) dimensions.setText(dimensions(layout));
            } catch (IllegalArgumentException error) {
                validation.setText(error.getMessage());
            }
        };
        for (EditText widget : new EditText[]{name, width, height, left, right, top, bottom, product, price, subtitle, corner, gap}) {
            observe(widget, ignored -> refresh.run());
        }
        android.widget.AdapterView.OnItemSelectedListener selectionChanged = new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) { refresh.run(); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        };
        alignment.setOnItemSelectedListener(selectionChanged);
        typography.setOnItemSelectedListener(selectionChanged);
        border.setOnCheckedChangeListener((widget, checked) -> refresh.run());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(creating ? "Novo modelo" : "Tamanho e margens")
                .setView(dialogScroll(form)).setNegativeButton("Cancelar", null)
                .setPositiveButton(creating ? "Criar modelo" : "Aplicar", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                read.run();
                if (creating) library.add(layout);
                else library.update(layout);
                dialog.dismiss();
                useCurrent();
            } catch (IllegalArgumentException error) {
                validation.setText(error.getMessage());
                notice(error.getMessage());
            }
        });
    }

    private void showFooterSettings(Label label) {
        LinearLayout form = dialogForm();
        addPreview(form, label);
        LabelPreview preview = (LabelPreview) form.findViewWithTag("label_preview");
        TextView imageStatus = text("", 14, MUTED, false);
        form.addView(imageStatus);
        EditText height = field(form, "Altura do rodapé (mm)", numbers(label.footerHeightMm), 8,
                InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL, null);
        Spinner repeats = spinner(form, "Repetições lado a lado", new String[]{"1", "2", "3", "4"}, label.footerRepeats - 1);
        CheckBox separator = new CheckBox(this);
        separator.setText("Imprimir linha acima do rodapé");
        separator.setChecked(label.footerSeparator);
        form.addView(separator);
        TextView validation = text("", 14, RED, true);
        form.addView(validation);
        Runnable read = () -> {
            label.footerHeightMm = decimalValue(height);
            label.footerRepeats = repeats.getSelectedItemPosition() + 1;
            label.footerSeparator = separator.isChecked();
            label.validate();
        };
        Runnable refresh = () -> {
            imageStatus.setText(label.footerPngBase64.isEmpty() ? "Escolha um arquivo PNG ou JPEG." : "Logo adicionado ao modelo.");
            try {
                read.run();
                preview.setLabel(label);
                validation.setText("");
            } catch (IllegalArgumentException error) {
                validation.setText(error.getMessage());
            }
        };
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Rodapé e logo").setView(dialogScroll(form))
                .setNegativeButton("Cancelar", null).setPositiveButton("Aplicar", null).create();
        actionPair(form, "Escolher logo", () -> chooseFooterImage(file -> {
            if (!dialog.isShowing()) return;
            Button apply = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            apply.setEnabled(false);
            imageStatus.setText(R.string.logo_loading);
            io.execute(() -> {
                try (InputStream source = getContentResolver().openInputStream(file)) {
                    if (source == null) throw new IOException("Não foi possível abrir a imagem.");
                    String image = FooterArtwork.prepare(source);
                    returnToUi(() -> {
                        if (!dialog.isShowing()) return;
                        label.footerPngBase64 = image;
                        apply.setEnabled(true);
                        refresh.run();
                    });
                } catch (IOException | IllegalArgumentException | SecurityException error) {
                    returnToUi(() -> {
                        if (!dialog.isShowing()) return;
                        apply.setEnabled(true);
                        refresh.run();
                        message("Não foi possível usar o logo", "Escolha um arquivo PNG ou JPEG disponível no aparelho, de até 8 MB.");
                    });
                }
            });
        }), "Remover logo", () -> {
            label.footerPngBase64 = "";
            refresh.run();
        });
        observe(height, ignored -> refresh.run());
        repeats.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) { refresh.run(); }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        separator.setOnCheckedChangeListener((widget, checked) -> refresh.run());
        dialog.show();
        refresh.run();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            try {
                read.run();
                library.update(label);
                dialog.dismiss();
                useCurrent();
            } catch (IllegalArgumentException error) {
                validation.setText(error.getMessage());
            }
        });
    }

    private void chooseFooterImage(Consumer<Uri> result) {
        Intent request = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/png", "image/jpeg"});
        try {
            footerImageResult = result;
            startActivityForResult(request, FOOTER_IMAGE);
        } catch (android.content.ActivityNotFoundException error) {
            footerImageResult = null;
            message("Arquivos indisponíveis", "Nenhum gerenciador de arquivos foi encontrado.");
        }
    }

    private void showPrinterSettings() {
        LinearLayout form = dialogForm();
        String[] modes = {"Sistema Android (PDF)", "Direta por rede · ZPL", "Direta por rede · TSPL",
                "USB OTG · ZPL", "USB OTG · TSPL"};
        Spinner mode = spinner(form, "Método de impressão", modes, printerPreferences.getInt("mode", 0));
        TextView system = text("Escolha a impressora no serviço de impressão do Android.", 14, MUTED, false);
        form.addView(system);
        LinearLayout direct = column();
        LinearLayout network = column();
        EditText host = field(network, "IP ou hostname", printerPreferences.getString("host", ""), 200,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, null);
        host.setHint("192.168.1.50");
        int integer = InputType.TYPE_CLASS_NUMBER;
        EditText port = field(network, "Porta TCP", printerPreferences.getString("port", "9100"), 5, integer, null);
        direct.addView(network);
        TextView usb = text("Conecte uma impressora térmica compatível com um cabo ou adaptador USB OTG.", 14, MUTED, false);
        direct.addView(usb);
        String[] resolution = {"203 dpi", "300 dpi", "600 dpi"};
        Spinner dpi = spinner(direct, "Resolução da impressora", resolution, printerPreferences.getInt("dpiIndex", 0));
        EditText gap = field(direct, "Espaço após a etiqueta (mm, TSPL)", printerPreferences.getString("gap", "2"), 6,
                integer | InputType.TYPE_NUMBER_FLAG_DECIMAL, null);
        direct.addView(text("Use a linguagem e a resolução da sua impressora. Em ZPL o espaçamento segue a calibração do equipamento.", 13, MUTED, false));
        form.addView(direct);
        action(form, "Perfil Elgin L42 Pro Full", false, () -> {
            mode.setSelection(1);
            dpi.setSelection(0);
            port.setText("9100");
        });
        action(network, "Buscar na rede", false, () -> {
            hideKeyboard();
            showPrinterDiscovery(printer -> {
                host.setText(printer.host());
                port.setText(String.valueOf(printer.port()));
            });
        });
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int pos, long id) {
                system.setVisibility(pos == 0 ? View.VISIBLE : View.GONE);
                direct.setVisibility(pos == 0 ? View.GONE : View.VISIBLE);
                network.setVisibility(pos == 1 || pos == 2 ? View.VISIBLE : View.GONE);
                usb.setVisibility(pos >= 3 ? View.VISIBLE : View.GONE);
                gap.setEnabled(pos == 2 || pos == 4);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) { }
        });
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Impressora").setView(dialogScroll(form))
                .setNegativeButton("Cancelar", null).setPositiveButton("Salvar", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int method = mode.getSelectedItemPosition();
            try {
                if (method != 0) {
                    PrintParameters params = printParameters(method, dpi.getSelectedItemPosition(), value(gap));
                    if (method < 3) printerConfig(value(host), value(port), params);
                }
                printerPreferences.edit().putInt("mode", method).putString("host", value(host))
                        .putString("port", value(port)).putInt("dpiIndex", dpi.getSelectedItemPosition())
                        .putString("gap", value(gap)).apply();
                dialog.dismiss();
                notice("Impressora configurada.");
            } catch (IllegalArgumentException error) {
                notice(error.getMessage());
            }
        });
    }

    private void showPrinterDiscovery(Consumer<PrinterDiscovery.Printer> select) {
        LinearLayout form = dialogForm();
        TextView status = text("Buscando impressoras na mesma rede…", 14, MUTED, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        form.addView(status);
        LinearLayout results = column();
        form.addView(results);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Buscar na rede").setView(dialogScroll(form))
                .setNegativeButton("Fechar", null).create();
        PrinterDiscovery discovery = new PrinterDiscovery(this, new PrinterDiscovery.Listener() {
            @Override public void onPrinterFound(PrinterDiscovery.Printer printer) {
                if (!dialog.isShowing()) return;
                status.setText(R.string.printer_discovery_found);
                action(results, printer.name() + "\n" + printer.host() + ":" + printer.port(), false, () -> {
                    select.accept(printer);
                    dialog.dismiss();
                });
            }

            @Override public void onFinished(String error) {
                if (!dialog.isShowing()) return;
                if (error != null) status.setText(error);
                else if (results.getChildCount() == 0) status.setText(R.string.printer_discovery_empty);
            }
        });
        activeDiscovery = discovery;
        dialog.setOnDismissListener(box -> {
            discovery.close();
            if (activeDiscovery == discovery) activeDiscovery = null;
        });
        dialog.show();
        discovery.start();
    }

    private record PrintParameters(ThermalPrinter.Protocol protocol, int dpi, double gapMm) { }

    private PrintParameters printParameters(int method, int dpiIndex, String gap) {
        boolean tspl = method == 2 || method == 4;
        try {
            double gapMm = tspl ? Double.parseDouble(gap.replace(',', '.')) : 0;
            if (!Double.isFinite(gapMm) || gapMm < 0 || gapMm > 25) throw new NumberFormatException();
            int[] resolutions = {203, 300, 600};
            return new PrintParameters(tspl ? ThermalPrinter.Protocol.TSPL : ThermalPrinter.Protocol.ZPL,
                    resolutions[dpiIndex], gapMm);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Use um espaço entre 0 e 25 mm.");
        }
    }

    private ThermalPrinter.Config printerConfig(String host, String port, PrintParameters params) {
        if (host.isEmpty() || !host.matches("[a-zA-Z0-9.:%_\\-\\[\\]]+")) {
            throw new IllegalArgumentException("Informe o IP ou hostname da impressora.");
        }
        try {
            int portNumber = Integer.parseInt(port);
            return new ThermalPrinter.Config(host, portNumber, params.protocol(), params.dpi(), params.gapMm());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Use uma porta TCP entre 1 e 65535.");
        }
    }

    private void showPrint() {
        if (sending || usbPermissionReceiver != null) return;
        if (draft.product.trim().isEmpty() && draft.price.trim().isEmpty() && draft.subtitle.trim().isEmpty()
                && draft.footerPngBase64.isEmpty()) {
            message("Etiqueta vazia", "Preencha um campo de conteúdo ou adicione um logo antes de imprimir.");
            return;
        }
        if (!saveDraft()) return;
        hideKeyboard();
        int mode = printerPreferences.getInt("mode", 0);
        Label snapshot = draft.copy();
        if (mode == 0) {
            try {
                AndroidLabelPrint.print(this, snapshot);
            } catch (RuntimeException error) {
                message("Serviço de impressão indisponível", "Configure um serviço de impressão compatível nas configurações do Android.");
            }
            return;
        }
        try {
            PrintParameters params = printParameters(mode, printerPreferences.getInt("dpiIndex", 0),
                    printerPreferences.getString("gap", "2"));
            if (mode >= 3) {
                chooseUsbPrinter(snapshot, params);
                return;
            }
            ThermalPrinter.Config config = printerConfig(printerPreferences.getString("host", ""),
                    printerPreferences.getString("port", "9100"), params);
            confirmCopies(snapshot, config.protocol() + "  ·  " + config.host(), quantity -> sendPrintJob(
                    () -> ThermalPrinter.print(snapshot, config, quantity),
                    "Confira a conexão com " + config.host() + ":" + config.port() + " e a saída da impressora antes de reenviar."));
        } catch (IllegalArgumentException error) {
            message("Confira a configuração da impressora", error.getMessage());
        }
    }

    private void confirmCopies(Label snapshot, String connection, Consumer<Integer> send) {
        LinearLayout form = dialogForm();
        form.addView(text(snapshot.product + "  " + snapshot.price, 18, INK, true));
        form.addView(text(dimensions(snapshot) + "  ·  " + connection, 14, MUTED, false));
        EditText copies = field(form, "Cópias", "1", 3, InputType.TYPE_CLASS_NUMBER, null);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Enviar para a impressora").setView(form)
                .setNegativeButton("Cancelar", null).setPositiveButton("Enviar", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int quantity;
            try {
                quantity = Integer.parseInt(value(copies));
                if (quantity < 1 || quantity > 999) throw new NumberFormatException();
            } catch (NumberFormatException error) {
                copies.setError("Use de 1 a 999 cópias.");
                return;
            }
            dialog.dismiss();
            send.accept(quantity);
        });
    }

    private void chooseUsbPrinter(Label snapshot, PrintParameters params) {
        List<UsbDevice> devices = UsbLabelPrinter.supportedDevices(this);
        if (devices.isEmpty()) {
            message("Impressora USB indisponível", "Conecte uma impressora compatível ao celular e confira se o aparelho aceita USB OTG.");
            return;
        }
        if (devices.size() == 1) {
            confirmUsb(devices.get(0), snapshot, params);
            return;
        }
        String[] names = devices.stream().map(this::usbName).toArray(String[]::new);
        new AlertDialog.Builder(this).setTitle("Escolher impressora USB")
                .setItems(names, (dialog, selected) -> confirmUsb(devices.get(selected), snapshot, params))
                .setNegativeButton("Cancelar", null).show();
    }

    private String usbName(UsbDevice device) {
        String name = device.getProductName();
        return name == null || name.trim().isEmpty()
                ? String.format(Locale.ROOT, "USB %04X:%04X", device.getVendorId(), device.getProductId()) : name;
    }

    private void confirmUsb(UsbDevice device, Label snapshot, PrintParameters params) {
        confirmCopies(snapshot, params.protocol() + "  ·  " + usbName(device), quantity -> {
            Runnable send = () -> sendPrintJob(() -> UsbLabelPrinter.print(this, device, snapshot,
                    params.protocol(), params.dpi(), params.gapMm(), quantity),
                    "Confira o cabo USB, a alimentação e a saída da impressora antes de reenviar.");
            if (UsbLabelPrinter.hasPermission(this, device)) send.run();
            else requestUsbPermission(device, send);
        });
    }

    private void requestUsbPermission(UsbDevice device, Runnable send) {
        String action = getPackageName() + ".USB_PERMISSION." + UUID.randomUUID();
        usbPermissionReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent response) {
                if (!action.equals(response.getAction())) return;
                clearUsbPermissionReceiver();
                if (UsbLabelPrinter.hasPermission(MainActivity.this, device)) send.run();
                else notice("Permissão USB não concedida.");
            }
        };
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbPermissionReceiver, new IntentFilter(action), RECEIVER_NOT_EXPORTED);
        else registerReceiver(usbPermissionReceiver, new IntentFilter(action));
        PendingIntent reply = PendingIntent.getBroadcast(this, 0, new Intent(action).setPackage(getPackageName()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
        try {
            UsbLabelPrinter.requestPermission(this, device, reply);
        } catch (RuntimeException error) {
            clearUsbPermissionReceiver();
            notice("Conecte novamente a impressora USB e tente de novo.");
        }
    }

    private void clearUsbPermissionReceiver() {
        if (usbPermissionReceiver == null) return;
        unregisterReceiver(usbPermissionReceiver);
        usbPermissionReceiver = null;
    }

    @FunctionalInterface private interface PrintJob { void send() throws IOException; }

    private void sendPrintJob(PrintJob job, String connectionError) {
        sending = true;
        show(EDITOR);
        io.execute(() -> {
            String failure;
            try {
                job.send();
                failure = null;
            } catch (IllegalArgumentException error) {
                failure = error.getMessage();
            } catch (IOException | SecurityException error) {
                failure = connectionError;
            }
            String result = failure;
            returnToUi(() -> {
                sending = false;
                if (tab == EDITOR) show(EDITOR);
                if (result == null) notice("Etiqueta enviada. Confira a saída na impressora.");
                else message("Falha no envio", result);
            });
        });
    }

    private void chooseImport() {
        Intent request = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(request, IMPORT);
        } catch (android.content.ActivityNotFoundException error) {
            message("Arquivos indisponíveis", "Nenhum gerenciador de arquivos foi encontrado.");
        }
    }

    private void chooseExport() {
        try {
            exportJson = LabelLibrary.encode(draft).toString(2) + "\n";
            String fileName = draft.name.replaceAll("[^\\p{L}\\p{N} _.-]", "_").trim();
            Intent request = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                    .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, fileName + ".etiqueta.json");
            startActivityForResult(request, EXPORT);
        } catch (JSONException | IllegalArgumentException error) {
            message("Revise o modelo", error.getMessage());
        } catch (android.content.ActivityNotFoundException error) {
            message("Arquivos indisponíveis", "Nenhum gerenciador de arquivos foi encontrado.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == UpdateController.INSTALL_PERMISSION_REQUEST) {
            updates.permissionResult();
            return;
        }
        if (request == FOOTER_IMAGE) {
            Consumer<Uri> target = footerImageResult;
            footerImageResult = null;
            if (target != null && result == RESULT_OK && data != null && data.getData() != null) target.accept(data.getData());
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (request == EXPORT) exportJson = null;
            return;
        }
        Uri file = data.getData();
        if (request == IMPORT) io.execute(() -> importLabel(file));
        if (request == EXPORT && exportJson != null) {
            String contents = exportJson;
            exportJson = null;
            io.execute(() -> exportLabel(file, contents));
        }
    }

    private void importLabel(Uri file) {
        try (InputStream source = getContentResolver().openInputStream(file)) {
            if (source == null) throw new IOException("Não foi possível abrir o arquivo.");
            ByteArrayOutputStream contents = new ByteArrayOutputStream();
            byte[] bytes = new byte[4096];
            for (int read = source.read(bytes); read != -1; read = source.read(bytes)) {
                if (contents.size() + read > MAX_MODEL_BYTES) throw new IOException("O modelo JSON deve ter até 160 KB.");
                contents.write(bytes, 0, read);
            }
            String json = new String(contents.toByteArray(), StandardCharsets.UTF_8);
            if (json.startsWith("\uFEFF")) json = json.substring(1);
            Label label = LabelLibrary.decode(new JSONObject(json));
            returnToUi(() -> beforeSwitch(() -> {
                library.add(label);
                useCurrent();
                notice("Modelo importado.");
            }));
        } catch (JSONException error) {
            returnToUi(() -> message("Formato incompatível", "Escolha um JSON exportado pelo Etiqueta Ágil. Para migrar um .BTW, recrie a etiqueta usando a prévia e as medidas do BarTender."));
        } catch (IllegalArgumentException error) {
            returnToUi(() -> message("Revise o arquivo", error.getMessage()));
        } catch (IOException | SecurityException error) {
            returnToUi(() -> message("Falha na importação", "Confira se o arquivo está disponível e se o JSON tem até 160 KB."));
        }
    }

    private void exportLabel(Uri file, String contents) {
        try (OutputStream output = getContentResolver().openOutputStream(file, "wt")) {
            if (output == null) throw new IOException();
            output.write(contents.getBytes(StandardCharsets.UTF_8));
        } catch (IOException | SecurityException error) {
            returnToUi(() -> message("Falha na exportação", "Escolha uma pasta com permissão de gravação e tente novamente."));
            return;
        }
        returnToUi(() -> notice("Modelo exportado em JSON."));
    }

    private void returnToUi(Runnable action) {
        runOnUiThread(() -> {
            if (!isDestroyed() && !isFinishing()) action.run();
        });
    }

    private void heading(LinearLayout parent, String title, String subtitle) {
        TextView heading = text(title, 29, INK, true);
        if (Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
        parent.addView(heading);
        TextView detail = text(subtitle, 14, MUTED, false);
        detail.setPadding(0, dp(3), 0, dp(4));
        parent.addView(detail);
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = column();
        card.setPadding(dp(13), dp(12), dp(13), dp(12));
        card.setBackground(shape(WHITE, 16, LINE));
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(-1, -2);
        slot.topMargin = dp(12);
        parent.addView(card, slot);
        return card;
    }

    private LinearLayout dialogForm() {
        LinearLayout form = column();
        form.setPadding(dp(22), dp(8), dp(22), dp(14));
        form.setFocusableInTouchMode(true);
        return form;
    }

    private ScrollView dialogScroll(LinearLayout form) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        return scroll;
    }

    private EditText field(LinearLayout parent, String title, String initial, int max, int type, Consumer<String> changed) {
        TextView caption = text(title, 13, MUTED, true);
        caption.setPadding(0, dp(9), 0, dp(4));
        parent.addView(caption);
        EditText edit = new EditText(this);
        edit.setId(View.generateViewId());
        caption.setLabelFor(edit.getId());
        boolean singleLine = (type & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0;
        edit.setSingleLine(singleLine);
        edit.setInputType(type);
        if ((type & InputType.TYPE_MASK_CLASS) == InputType.TYPE_CLASS_NUMBER
                && (type & InputType.TYPE_NUMBER_FLAG_DECIMAL) != 0) {
            edit.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789.,"));
            edit.setRawInputType(type);
        }
        if (type == InputType.TYPE_CLASS_TEXT) {
            edit.setInputType(type | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        }
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        edit.setTextColor(INK);
        edit.setHintTextColor(MUTED);
        edit.setTextSize(16);
        edit.setBackground(shape(0xFFFCFAF5, 9, LINE));
        edit.setPadding(dp(11), dp(9), dp(11), dp(9));
        edit.setMinHeight(dp(44));
        edit.setText(initial);
        edit.setSelectAllOnFocus(singleLine);
        parent.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        if (changed != null) observe(edit, changed);
        return edit;
    }

    private void observe(EditText field, Consumer<String> changed) {
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable editable) { changed.accept(editable.toString()); }
        });
    }

    private Spinner spinner(LinearLayout parent, String label, String[] values, int selected) {
        TextView title = text(label, 13, MUTED, true);
        title.setPadding(0, dp(9), 0, 0);
        parent.addView(title);
        Spinner spinner = new Spinner(this);
        spinner.setId(View.generateViewId());
        title.setLabelFor(spinner.getId());
        ArrayAdapter<String> options = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, values);
        options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(options);
        spinner.setSelection(selected);
        parent.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        return spinner;
    }

    private void action(LinearLayout parent, String label, boolean primary, Runnable action) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(46));
        params.topMargin = dp(10);
        parent.addView(button(label, primary, action), params);
    }

    private void actionPair(LinearLayout parent, String first, Runnable firstAction, String second, Runnable secondAction) {
        LinearLayout row = row();
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, dp(46), 1);
        left.rightMargin = dp(8);
        row.addView(button(first, false, firstAction), left);
        row.addView(button(second, false, secondAction), new LinearLayout.LayoutParams(0, dp(46), 1));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(10);
        parent.addView(row, params);
    }

    private Button button(String label, boolean primary, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(primary ? WHITE : INK);
        button.setTextSize(14);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setStateListAnimator(null);
        button.setBackground(touch(primary ? INK : GREEN, 10, 0, primary ? 0x35FFFFFF : 0x22000000));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private TextView text(String label, float size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return text;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        return new LinearLayout(this);
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private RippleDrawable touch(int fill, int radius, int stroke, int ripple) {
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape(fill, radius, stroke), shape(Color.WHITE, radius, 0));
    }

    private String value(EditText field) {
        return field.getText().toString().trim();
    }

    private double decimalValue(EditText field) {
        try {
            return Double.parseDouble(value(field).replace(',', '.'));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Preencha as medidas com números válidos.");
        }
    }

    private String dimensions(Label label) {
        return numbers(label.widthMm) + " × " + numbers(label.heightMm) + " mm";
    }

    private String numbers(double measure) {
        return new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(PT)).format(measure);
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus != null) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(focus.getWindowToken(), 0);
    }

    private void notice(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void message(String title, String body) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(body).setPositiveButton("OK", null).show();
    }
}
