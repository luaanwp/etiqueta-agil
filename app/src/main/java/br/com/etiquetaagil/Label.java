package br.com.etiquetaagil;

public final class Label {
    public String name = "Preço de balcão";
    public String product = "Cimento";
    public String price = "R$ 57,00";
    public String subtitle = "";
    public double widthMm = 80, heightMm = 45;
    public double marginLeftMm = 4, marginTopMm = 3, marginRightMm = 4, marginBottomMm = 3;
    public double productSizeMm = 7, priceSizeMm = 11, subtitleSizeMm = 3;
    public double contentGapMm = 1.25, cornerRadiusMm = 0;
    public String alignment = "center";
    public String typeStyle = "condensed";
    public boolean border;
    public String footerPngBase64 = "";
    public double footerHeightMm = 8;
    public int footerRepeats = 1;
    public boolean footerSeparator;

    public Label copy() {
        Label result = new Label();
        result.name = name;
        result.product = product;
        result.price = price;
        result.subtitle = subtitle;
        result.widthMm = widthMm;
        result.heightMm = heightMm;
        result.marginLeftMm = marginLeftMm;
        result.marginTopMm = marginTopMm;
        result.marginRightMm = marginRightMm;
        result.marginBottomMm = marginBottomMm;
        result.productSizeMm = productSizeMm;
        result.priceSizeMm = priceSizeMm;
        result.subtitleSizeMm = subtitleSizeMm;
        result.contentGapMm = contentGapMm;
        result.cornerRadiusMm = cornerRadiusMm;
        result.alignment = alignment;
        result.typeStyle = typeStyle;
        result.border = border;
        result.footerPngBase64 = footerPngBase64;
        result.footerHeightMm = footerHeightMm;
        result.footerRepeats = footerRepeats;
        result.footerSeparator = footerSeparator;
        return result;
    }

    public void validate() {
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("Digite o nome do modelo.");
        }
        checkText(name, 60, "O nome do modelo");
        if (product == null || product.length() > 100
                || product.chars().anyMatch(character -> character != '\n' && Character.isISOControl(character))) {
            throw new IllegalArgumentException("O produto aceita até 100 caracteres, incluindo quebras de linha.");
        }
        checkText(price, 40, "O preço");
        checkText(subtitle, 100, "O texto extra");
        checkRange(widthMm, 10, 220, "A largura");
        checkRange(heightMm, 10, 300, "A altura");
        checkRange(marginLeftMm, 0, widthMm, "A margem esquerda");
        checkRange(marginRightMm, 0, widthMm, "A margem direita");
        checkRange(marginTopMm, 0, heightMm, "A margem superior");
        checkRange(marginBottomMm, 0, heightMm, "A margem inferior");
        if (widthMm - marginLeftMm - marginRightMm < 2 || heightMm - marginTopMm - marginBottomMm < 2) {
            throw new IllegalArgumentException("Deixe ao menos 2 mm de área útil em cada direção.");
        }
        checkRange(productSizeMm, 1, 35, "A fonte do produto");
        checkRange(priceSizeMm, 1, 35, "A fonte do preço");
        checkRange(subtitleSizeMm, 1, 35, "A fonte do texto extra");
        checkRange(contentGapMm, 0, 15, "O espaço entre os textos");
        checkRange(cornerRadiusMm, 0, Math.min(widthMm, heightMm) / 2, "O raio dos cantos");
        checkRange(footerHeightMm, 1, 60, "A altura do rodapé");
        if (footerRepeats < 1 || footerRepeats > 4) {
            throw new IllegalArgumentException("Escolha de 1 a 4 imagens lado a lado no rodapé.");
        }
        if (footerPngBase64 == null) throw new IllegalArgumentException("Imagem de rodapé inválida.");
        if (!footerPngBase64.isEmpty() && heightMm - marginTopMm - marginBottomMm - footerHeightMm < 2) {
            throw new IllegalArgumentException("Deixe ao menos 2 mm acima do rodapé para o conteúdo.");
        }
        if (!"left".equals(alignment) && !"center".equals(alignment) && !"right".equals(alignment)) {
            throw new IllegalArgumentException("Alinhamento inválido.");
        }
        if (!"condensed".equals(typeStyle) && !"retail".equals(typeStyle)) {
            throw new IllegalArgumentException("Estilo de texto inválido.");
        }
    }

    private static void checkText(String value, int max, String field) {
        if (value == null || value.length() > max || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(field + " aceita até " + max + " caracteres em uma linha.");
        }
    }

    private static void checkRange(double value, double min, double max, String field) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(field + " está fora do intervalo permitido (" + min + "–" + max + " mm).");
        }
    }
}
