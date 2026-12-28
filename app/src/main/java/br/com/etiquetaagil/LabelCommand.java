package br.com.etiquetaagil;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Interpreta comandos de edição em português sem enviar a etiqueta a um servidor. */
public final class LabelCommand {
    private static final Locale BRAZIL = Locale.forLanguageTag("pt-BR");
    private static final String EDIT_VERB = "(?:mude|mudar|altere|alterar|troque|trocar|edite|editar"
            + "|atualize|atualizar|substitua|substituir|coloque|colocar|deixe|deixar)";
    private static final String DESTINATION = "(?:para|pra|pro)";
    private static final String PRICE_FIELD = "(?:pre[cç]o|valor)";
    private static final String FIELD = "(?:nome(?:\\s+d[eo]\\s+produto)?|produto|" + PRICE_FIELD
            + "|subt[ií]tulo|descri[cç][aã]o|texto extra)";

    private static final Pattern LEADING_FILLER = pattern("^(?:(?:agora|s[oó]|apenas|por favor)[,\\s]+)+");
    private static final Pattern TRAILING_FILLER = pattern("[,\\s]+por favor[.!]?$");
    private static final Pattern TRANSFER = pattern("^(?:" + EDIT_VERB
            + "\\s+(?:(?:a\\s+)?etiqueta\\s+)?)?de\\s+(.+?)\\s+" + DESTINATION + "\\s+(.+)$");
    private static final Pattern FIELD_COMMAND = pattern("^(?:" + EDIT_VERB
            + "\\s+)?(?:(?:o|a)\\s+)?(" + FIELD + ")(?:\\s*[:=]\\s*|\\s+)(?:"
            + DESTINATION + "\\s+)?(.+)$");
    private static final Pattern FOLLOWING_FIELD = pattern("(?:,\\s*|\\s+e\\s+)(?=(?:[oa]\\s+)?"
            + FIELD + "(?:\\s|[:=]))");
    private static final Pattern FROM_VALUE = pattern("^de\\s+(.+?)\\s+" + DESTINATION + "\\s+(.+)$");

    private static final String DIGITS = "[0-9]+(?:[.,][0-9]+)*";
    private static final String ONES = "(?:uma?|dois|duas|tr[eê]s|quatro|cinco|seis|sete|oito|nove)";
    private static final String TEENS = "(?:dez|onze|doze|treze|quatorze|catorze|quinze|dezesseis"
            + "|dezessete|dezoito|dezenove)";
    private static final String TENS = "(?:vinte|trinta|quarenta|cinquenta|sessenta|setenta|oitenta|noventa)";
    private static final String HUNDREDS = "(?:cento|duzent[oa]s|trezent[oa]s|quatrocent[oa]s"
            + "|quinhent[oa]s|seiscent[oa]s|setecent[oa]s|oitocent[oa]s|novecent[oa]s)";
    private static final String UNDER_HUNDRED = "(?:" + TENS + "(?: e " + ONES + ")?|" + TEENS
            + "|" + ONES + ")";
    private static final String UNDER_THOUSAND = "(?:" + HUNDREDS + "(?: e " + UNDER_HUNDRED
            + ")?|cem|" + UNDER_HUNDRED + ")";
    private static final String SPOKEN_NUMBER = "(?:(?:" + UNDER_THOUSAND + " )?mil(?: (?:e )?"
            + UNDER_THOUSAND + ")?|" + UNDER_THOUSAND + "|zero)";
    private static final String QUANTITY = "(?:" + DIGITS + "|" + SPOKEN_NUMBER + ")";
    private static final String REAL = "(?:real|reais)";
    private static final String CENTS_SUFFIX = "(?: e (" + QUANTITY + ") centavos?)?";
    private static final String MONEY_VALUE = "(?:R\\$\\s*)?(" + QUANTITY + ")(?: " + REAL + CENTS_SUFFIX + ")?";
    private static final String CENTS_VALUE = "(" + QUANTITY + ") centavos?";

    private static final Pattern CURRENCY_PREFIX = pattern("^(.*?)\\s*(R\\$.*)$");
    private static final Pattern CURRENCY_SUFFIX = pattern("^(?:(.+?)\\s+)?(" + QUANTITY + " "
            + REAL + CENTS_SUFFIX + ")\\.?$");
    private static final Pattern PRICE_MENTION = pattern("\\b" + QUANTITY + " " + REAL + "\\b");
    private static final Pattern MONEY = pattern("^" + MONEY_VALUE + "\\.?$");
    private static final Pattern CENTS_ONLY = pattern("^" + CENTS_VALUE + "\\.?$");
    private static final Pattern MARKED_PRICE = pattern("^(.+?)(?:,\\s*|\\s+(?:(?:e|com)\\s+)?)(?:o\\s+)?"
            + PRICE_FIELD + "(?:\\s*[:=]\\s*|\\s+)(?:(?:de|" + DESTINATION + ")\\s+)?"
            + "([-−]?(?:" + MONEY_VALUE + "|" + CENTS_VALUE + "))\\.?$");
    private static final Pattern BR_NUMBER = pattern("^(?:[0-9]+|[0-9]{1,3}(?:\\.[0-9]{3})+)(?:,[0-9]{1,2})?$");
    private static final Pattern DOT_DECIMAL = pattern("^[0-9]+\\.[0-9]{1,2}$");

    private enum Field { PRODUCT, PRICE, SUBTITLE }

    private LabelCommand() {}

    public static final class Proposal {
        public final Label label;
        public final boolean productChanged;
        public final boolean priceChanged;
        public final boolean subtitleChanged;

        private Proposal(Label original, Label edited) {
            label = edited;
            productChanged = !Objects.equals(original.product, edited.product);
            priceChanged = !Objects.equals(original.price, edited.price);
            subtitleChanged = !Objects.equals(original.subtitle, edited.subtitle);
        }
    }

    public static Proposal propose(String command, Label original) {
        String input = normalizeWhitespace(command);
        if (input.isEmpty()) {
            throw new IllegalArgumentException("Escreva ou fale o que deseja alterar na etiqueta.");
        }
        if (input.length() > 1000) {
            throw new IllegalArgumentException("Digite um comando de até 1.000 caracteres.");
        }
        input = LEADING_FILLER.matcher(input).replaceFirst("");
        input = TRAILING_FILLER.matcher(input).replaceFirst("");

        Label edited = original.copy();
        Matcher transfer = TRANSFER.matcher(input);
        if (transfer.matches()) {
            applyTransfer(transfer.group(1), transfer.group(2), original, edited);
        } else {
            applyFields(input, original, edited);
        }

        edited.validate();
        Proposal result = new Proposal(original, edited);
        if (!result.productChanged && !result.priceChanged && !result.subtitleChanged) {
            throw new IllegalArgumentException("A etiqueta já está com esses valores.");
        }
        return result;
    }

    private static void applyTransfer(String from, String to, Label original, Label edited) {
        ProductAndPrice previous = splitProductAndPrice(from);
        ProductAndPrice next = splitProductAndPrice(to);
        if (!previous.product.isEmpty()) verifyCurrent(Field.PRODUCT, previous.product, original);
        if (previous.price != null) verifyCurrent(Field.PRICE, previous.price, original);
        if (!next.product.isEmpty()) edited.product = next.product;
        if (next.price != null) setField(Field.PRICE, next.price, edited);
    }

    private static void applyFields(String input, Label original, Label edited) {
        EnumSet<Field> seen = EnumSet.noneOf(Field.class);
        for (String part : FOLLOWING_FIELD.split(input)) {
            Matcher assignment = FIELD_COMMAND.matcher(part.trim());
            if (!assignment.matches()) {
                throw new IllegalArgumentException("Diga qual campo alterar. Exemplo: “produto Areia e preço 180”.");
            }
            Field field = fieldFor(assignment.group(1));
            markField(seen, field);
            String value = assignment.group(2);
            Matcher fromValue = FROM_VALUE.matcher(value);
            if (fromValue.matches()) {
                verifyCurrent(field, fromValue.group(1), original);
                value = fromValue.group(2);
            }
            if (field == Field.PRODUCT) {
                ProductAndPrice update = splitMarkedPrice(value);
                if (update.price != null) {
                    markField(seen, Field.PRICE);
                    setField(Field.PRICE, update.price, edited);
                    value = update.product;
                }
            }
            setField(field, value, edited);
        }
    }

    private static void markField(EnumSet<Field> seen, Field field) {
        if (!seen.add(field)) throw duplicateField();
    }

    private static IllegalArgumentException duplicateField() {
        return new IllegalArgumentException("Informe um único valor novo para cada campo.");
    }

    private static Field fieldFor(String spokenName) {
        String field = folded(spokenName);
        if (field.equals("preco") || field.equals("valor")) return Field.PRICE;
        if (field.equals("subtitulo") || field.equals("descricao") || field.equals("texto extra")) {
            return Field.SUBTITLE;
        }
        return Field.PRODUCT;
    }

    private static void setField(Field field, String value, Label target) {
        switch (field) {
            case PRODUCT -> target.product = unquote(value);
            case PRICE -> {
                BigDecimal amount = parseMoney(value);
                BigDecimal current = moneyOrNull(target.price);
                if (current == null || current.compareTo(amount) != 0) {
                    target.price = String.format(BRAZIL, "R$ %,.2f", amount);
                }
            }
            case SUBTITLE -> target.subtitle = unquote(value);
        }
    }

    private static void verifyCurrent(Field field, String expected, Label current) {
        if (field == Field.PRICE) {
            BigDecimal currentAmount = moneyOrNull(current.price);
            if (currentAmount != null && currentAmount.compareTo(parseMoney(expected)) == 0) return;
            throw new IllegalArgumentException("O preço informado como atual é diferente do preço desta etiqueta.");
        }
        String currentText = field == Field.PRODUCT ? current.product : current.subtitle;
        if (folded(unquote(expected)).equals(folded(currentText))) return;
        String name = field == Field.PRODUCT ? "produto" : "subtítulo";
        throw new IllegalArgumentException("O " + name + " informado como atual é diferente do " + name
                + " desta etiqueta.");
    }

    private static ProductAndPrice splitProductAndPrice(String value) {
        ProductAndPrice marked = splitMarkedPrice(value);
        if (marked.price != null) return new ProductAndPrice(unquote(marked.product), marked.price);
        String text = unquote(value);
        Matcher prefixed = CURRENCY_PREFIX.matcher(text);
        if (prefixed.matches()) {
            return new ProductAndPrice(unquote(prefixed.group(1)), prefixed.group(2));
        }
        Matcher suffixed = CURRENCY_SUFFIX.matcher(text);
        if (suffixed.matches()) {
            return new ProductAndPrice(unquote(suffixed.group(1)), suffixed.group(2));
        }
        if (PRICE_MENTION.matcher(text).find()) throw invalidPrice();
        return new ProductAndPrice(text, null);
    }

    private static ProductAndPrice splitMarkedPrice(String value) {
        Matcher matcher = MARKED_PRICE.matcher(value.trim());
        if (!matcher.matches()) return new ProductAndPrice(value, null);
        String product = matcher.group(1).trim();
        if (MARKED_PRICE.matcher(product).matches()) throw duplicateField();
        return new ProductAndPrice(product, matcher.group(2));
    }

    private static BigDecimal moneyOrNull(String value) {
        try {
            return parseMoney(value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static BigDecimal parseMoney(String value) {
        String text = unquote(normalizeWhitespace(value));
        Matcher money = MONEY.matcher(text);
        if (money.matches()) {
            BigDecimal units = parseQuantity(money.group(1));
            if (money.group(2) == null) return units;
            if (units.stripTrailingZeros().scale() > 0) throw invalidPrice();
            return units.add(parseCents(money.group(2)));
        }
        Matcher cents = CENTS_ONLY.matcher(text);
        if (cents.matches()) return parseCents(cents.group(1));
        throw invalidPrice();
    }

    private static BigDecimal parseCents(String value) {
        BigDecimal cents = parseQuantity(value).stripTrailingZeros();
        if (cents.scale() > 0 || cents.compareTo(BigDecimal.valueOf(99)) > 0) throw invalidPrice();
        return cents.movePointLeft(2);
    }

    private static BigDecimal parseQuantity(String value) {
        if (BR_NUMBER.matcher(value).matches()) {
            return new BigDecimal(value.replace(".", "").replace(',', '.'));
        }
        if (DOT_DECIMAL.matcher(value).matches()) return new BigDecimal(value);
        if (Character.isDigit(value.charAt(0))) throw invalidPrice();

        int total = 0;
        int group = 0;
        for (String word : folded(value).split(" ")) {
            if (word.equals("mil")) {
                total = Math.max(1, group) * 1000;
                group = 0;
            } else if (!word.equals("e")) {
                group += spokenValue(word);
            }
        }
        return BigDecimal.valueOf(total + group);
    }

    private static int spokenValue(String word) {
        return switch (word) {
            case "zero" -> 0;
            case "um", "uma" -> 1;
            case "dois", "duas" -> 2;
            case "tres" -> 3;
            case "quatro" -> 4;
            case "cinco" -> 5;
            case "seis" -> 6;
            case "sete" -> 7;
            case "oito" -> 8;
            case "nove" -> 9;
            case "dez" -> 10;
            case "onze" -> 11;
            case "doze" -> 12;
            case "treze" -> 13;
            case "catorze", "quatorze" -> 14;
            case "quinze" -> 15;
            case "dezesseis" -> 16;
            case "dezessete" -> 17;
            case "dezoito" -> 18;
            case "dezenove" -> 19;
            case "vinte" -> 20;
            case "trinta" -> 30;
            case "quarenta" -> 40;
            case "cinquenta" -> 50;
            case "sessenta" -> 60;
            case "setenta" -> 70;
            case "oitenta" -> 80;
            case "noventa" -> 90;
            case "cem", "cento" -> 100;
            case "duzentas", "duzentos" -> 200;
            case "trezentas", "trezentos" -> 300;
            case "quatrocentas", "quatrocentos" -> 400;
            case "quinhentas", "quinhentos" -> 500;
            case "seiscentas", "seiscentos" -> 600;
            case "setecentas", "setecentos" -> 700;
            case "oitocentas", "oitocentos" -> 800;
            case "novecentas", "novecentos" -> 900;
            default -> throw invalidPrice();
        };
    }

    private static IllegalArgumentException invalidPrice() {
        return new IllegalArgumentException("Informe um preço em reais, como R$ 180,50 ou 180 reais.");
    }

    private static String normalizeWhitespace(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text, Normalizer.Form.NFC).replaceAll("[\\s\\p{Z}]+", " ").trim();
    }

    private static String folded(String text) {
        return Normalizer.normalize(normalizeWhitespace(text), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT);
    }

    private static String unquote(String text) {
        if (text == null) return "";
        String value = text.trim();
        if (value.length() >= 2 && ((value.startsWith("\"") && value.endsWith("\""))
                || (value.startsWith("“") && value.endsWith("”"))
                || (value.startsWith("'") && value.endsWith("'")))) {
            return value.substring(1, value.length() - 1).trim();
        }
        return value;
    }

    private static Pattern pattern(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    private record ProductAndPrice(String product, String price) {}
}
