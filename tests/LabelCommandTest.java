package br.com.etiquetaagil;

public final class LabelCommandTest {
    public static void main(String[] args) {
        Label current = new Label();
        current.subtitle = "Preço por unidade";
        current.widthMm = 91;
        current.marginLeftMm = 6.5;
        current.border = true;

        LabelCommand.Proposal example = LabelCommand.propose(
                "Agora só altere a etiqueta de Cimento R$57 para Areia R$ 180", current);
        expect(example.productChanged && example.priceChanged && !example.subtitleChanged, "Mudanças da proposta");
        expect("Areia".equals(example.label.product) && "R$ 180,00".equals(example.label.price), "Nome e preço");
        expect(current.name.equals(example.label.name) && current.subtitle.equals(example.label.subtitle), "Metadados");
        expect(example.label.widthMm == 91 && example.label.marginLeftMm == 6.5 && example.label.border, "Medidas");
        expect("Cimento".equals(current.product) && "R$ 57,00".equals(current.price), "Modelo original");

        LabelCommand.Proposal spoken = LabelCommand.propose(
                "de cimento cinquenta e sete reais pra Areia cento e oitenta reais e cinquenta centavos", current);
        expect("Areia".equals(spoken.label.product) && "R$ 180,50".equals(spoken.label.price), "Valores falados");
        expect("R$ 1.234,56".equals(LabelCommand.propose("mude o preço para 1.234,56", current).label.price),
                "Formato brasileiro");

        LabelCommand.Proposal product = LabelCommand.propose("troque o nome para Argamassa 20 kg", current);
        expect(product.productChanged && !product.priceChanged && "Argamassa 20 kg".equals(product.label.product),
                "Edição de campo único");
        LabelCommand.Proposal pair = LabelCommand.propose("produto Areia e preço 180 reais", current);
        expect("Areia".equals(pair.label.product) && "R$ 180,00".equals(pair.label.price), "Edição de dois campos");
        LabelCommand.Proposal implicitPrice = LabelCommand.propose("Troque o produto para BUCHA 1/4 preço 69", current);
        expect(implicitPrice.productChanged && implicitPrice.priceChanged && !implicitPrice.subtitleChanged,
                "Produto e preço sem conector devem ser duas mudanças");
        expect("BUCHA 1/4".equals(implicitPrice.label.product) && "R$ 69,00".equals(implicitPrice.label.price),
                "Fração do produto preservada e preço separado");
        expect(current.subtitle.equals(implicitPrice.label.subtitle) && implicitPrice.label.widthMm == 91,
                "Alteração combinada preserva o modelo");
        expect(!LabelCommand.propose("produto BUCHA 1/4", current).priceChanged, "Fração sem marcador não é preço");
        expect("Placa preço 69".equals(LabelCommand.propose("produto \"Placa preço 69\"", current).label.product),
                "Nome entre aspas é literal");
        LabelCommand.Proposal quotedProduct = LabelCommand.propose(
                "produto \"Placa preço 69\" valor: sessenta e nove reais e cinquenta centavos", current);
        expect("Placa preço 69".equals(quotedProduct.label.product) && "R$ 69,50".equals(quotedProduct.label.price),
                "Nome literal seguido de preço falado");
        expect("R$ 69,00".equals(LabelCommand.propose("de Cimento preço 57 para BUCHA 1/4 preço 69", current).label.price),
                "Substituição com preço marcado");
        LabelCommand.Proposal extra = LabelCommand.propose("texto extra: Saco de 20 kg", current);
        expect(!extra.productChanged && !extra.priceChanged && extra.subtitleChanged, "Edição de texto extra");

        reject("de Areia R$57 para Cimento R$ 180", current);
        reject("preço de R$ 58 para R$ 180", current);
        reject("de Cimento para Areia R$ 180,555", current);
        reject("de Cimento para Areia -180 reais", current);
        reject("produto Areia e produto Brita", current);
        reject("produto BUCHA 1/4 preço 69, preço 70", current);
        reject("produto BUCHA 1/4 preço -69", current);
        reject("produto " + "a".repeat(101), current);
        reject("preço R$ 57", current);
        reject("imprima cinco etiquetas", current);
        System.out.println("LabelCommandTest OK");
    }

    private static void reject(String command, Label current) {
        try {
            LabelCommand.propose(command, current);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("O comando deveria ser recusado: " + command);
    }

    private static void expect(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
