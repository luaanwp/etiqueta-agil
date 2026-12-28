package br.com.etiquetaagil;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

final class LabelLibrary {
    private static final String FORMAT = "etiqueta-agil";
    private final SharedPreferences preferences;
    final Map<String, Label> models = new LinkedHashMap<>();
    String activeId;

    LabelLibrary(Context context) {
        preferences = context.getSharedPreferences("label_library", Context.MODE_PRIVATE);
        try {
            JSONObject state = new JSONObject(preferences.getString("state", "{}"));
            JSONArray entries = state.optJSONArray("models");
            if (entries != null) {
                for (int index = 0; index < entries.length(); index++) {
                    JSONObject entry = entries.getJSONObject(index);
                    models.put(entry.getString("id"), decode(entry.getJSONObject("label")));
                }
            }
            activeId = state.optString("active");
        } catch (JSONException | IllegalArgumentException ignored) {
            // Keep the entries successfully decoded before an invalid entry.
        }
        if (models.isEmpty()) add(new Label());
        else if (!models.containsKey(activeId)) activeId = models.keySet().iterator().next();
    }

    Label current() {
        return models.get(activeId).copy();
    }

    void add(Label label) {
        label.validate();
        activeId = UUID.randomUUID().toString();
        models.put(activeId, label.copy());
        persist();
    }

    void update(Label label) {
        label.validate();
        models.put(activeId, label.copy());
        persist();
    }

    void select(String id) {
        if (!models.containsKey(id)) return;
        activeId = id;
        persist();
    }

    void remove(String id) {
        if (models.size() <= 1 || !models.containsKey(id)) return;
        models.remove(id);
        if (id.equals(activeId)) activeId = models.keySet().iterator().next();
        persist();
    }

    private void persist() {
        JSONArray entries = new JSONArray();
        try {
            for (Map.Entry<String, Label> model : models.entrySet()) {
                entries.put(new JSONObject().put("id", model.getKey()).put("label", encode(model.getValue())));
            }
            preferences.edit().putString("state", new JSONObject()
                    .put("active", activeId).put("models", entries).toString()).apply();
        } catch (JSONException error) {
            throw new IllegalStateException("Não foi possível salvar os modelos.", error);
        }
    }

    static JSONObject encode(Label label) throws JSONException {
        label.validate();
        if (!label.footerPngBase64.isEmpty()) FooterArtwork.bitmap(label.footerPngBase64);
        JSONObject data = new JSONObject().put("format", FORMAT).put("version", 1)
                .put("name", label.name).put("product", label.product).put("price", label.price)
                .put("subtitle", label.subtitle)
                .put("widthMm", label.widthMm).put("heightMm", label.heightMm)
                .put("marginLeftMm", label.marginLeftMm).put("marginTopMm", label.marginTopMm)
                .put("marginRightMm", label.marginRightMm).put("marginBottomMm", label.marginBottomMm)
                .put("productSizeMm", label.productSizeMm).put("priceSizeMm", label.priceSizeMm)
                .put("subtitleSizeMm", label.subtitleSizeMm).put("alignment", label.alignment)
                .put("border", label.border);
        if (label.contentGapMm != 1.25) data.put("contentGapMm", label.contentGapMm);
        if (label.cornerRadiusMm != 0) data.put("cornerRadiusMm", label.cornerRadiusMm);
        if (!"condensed".equals(label.typeStyle)) data.put("typeStyle", label.typeStyle);
        if (!label.footerPngBase64.isEmpty()) data.put("footerPngBase64", label.footerPngBase64);
        if (label.footerHeightMm != 8) data.put("footerHeightMm", label.footerHeightMm);
        if (label.footerRepeats != 1) data.put("footerRepeats", label.footerRepeats);
        if (label.footerSeparator) data.put("footerSeparator", true);
        return data;
    }

    static Label decode(JSONObject data) throws JSONException {
        if (!FORMAT.equals(data.optString("format")) || data.optDouble("version", 0) != 1) {
            throw new JSONException("Formato de modelo incompatível. Escolha um JSON do Etiqueta Ágil.");
        }
        Label label = new Label();
        label.name = string(data, "name");
        label.product = string(data, "product");
        label.price = string(data, "price");
        label.subtitle = string(data, "subtitle");
        label.widthMm = data.getDouble("widthMm");
        label.heightMm = data.getDouble("heightMm");
        label.marginLeftMm = data.getDouble("marginLeftMm");
        label.marginTopMm = data.getDouble("marginTopMm");
        label.marginRightMm = data.getDouble("marginRightMm");
        label.marginBottomMm = data.getDouble("marginBottomMm");
        label.productSizeMm = data.getDouble("productSizeMm");
        label.priceSizeMm = data.getDouble("priceSizeMm");
        label.subtitleSizeMm = data.getDouble("subtitleSizeMm");
        label.alignment = string(data, "alignment");
        Object border = data.get("border");
        if (!(border instanceof Boolean)) throw new JSONException("Borda inválida.");
        label.border = (Boolean) border;
        if (data.has("contentGapMm")) label.contentGapMm = data.getDouble("contentGapMm");
        if (data.has("cornerRadiusMm")) label.cornerRadiusMm = data.getDouble("cornerRadiusMm");
        if (data.has("typeStyle")) label.typeStyle = string(data, "typeStyle");
        if (data.has("footerPngBase64")) label.footerPngBase64 = string(data, "footerPngBase64");
        if (data.has("footerHeightMm")) label.footerHeightMm = data.getDouble("footerHeightMm");
        if (data.has("footerRepeats")) {
            double repeats = data.getDouble("footerRepeats");
            if (repeats != (int) repeats) throw new JSONException("Repetições inválidas no rodapé.");
            label.footerRepeats = (int) repeats;
        }
        if (data.has("footerSeparator")) {
            Object separator = data.get("footerSeparator");
            if (!(separator instanceof Boolean)) throw new JSONException("Separador de rodapé inválido.");
            label.footerSeparator = (Boolean) separator;
        }
        label.validate();
        if (!label.footerPngBase64.isEmpty()) FooterArtwork.bitmap(label.footerPngBase64);
        return label;
    }

    private static String string(JSONObject data, String key) throws JSONException {
        Object value = data.get(key);
        if (value instanceof String) return (String) value;
        throw new JSONException("Campo de texto inválido: " + key);
    }
}
