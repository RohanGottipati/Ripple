package dev.ripple.platform.workflow;

import dev.ripple.domain.contract.InputValue;
import dev.ripple.domain.contract.ValueKind;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import java.util.Optional;

/** Shared scalar normalization for declared defaults and supplied inputs. */
final class YamlInputValues {
    private static final int MAX_NUMERIC_LENGTH = 256;

    private YamlInputValues() {
    }

    static InputValue read(YamlNode node) {
        if (!(node instanceof YamlNode.Scalar scalar)) {
            return new InputValue(ValueKind.UNKNOWN, Optional.empty());
        }
        return switch (scalar.kind()) {
            case STRING -> scalar.text().contains("${{")
                    ? new InputValue(ValueKind.EXPRESSION, Optional.empty())
                    : literal(ValueKind.STRING, scalar.text());
            case BOOLEAN -> literal(ValueKind.BOOLEAN, scalar.text().toLowerCase(Locale.ROOT));
            case INTEGER, FLOAT -> numericValue(scalar.text());
            case NULL -> new InputValue(ValueKind.NULL, Optional.empty());
        };
    }

    private static InputValue numericValue(String text) {
        if (text.length() <= MAX_NUMERIC_LENGTH) {
            try {
                BigDecimal number;
                if (text.startsWith("0x")) {
                    number = new BigDecimal(new BigInteger(text.substring(2), 16));
                } else if (text.startsWith("0o")) {
                    number = new BigDecimal(new BigInteger(text.substring(2), 8));
                } else {
                    number = new BigDecimal(text);
                }
                return literal(ValueKind.NUMBER, number.stripTrailingZeros().toString());
            } catch (NumberFormatException | ArithmeticException exception) {
                // Nonfinite or excessively large values cannot be normalized reliably.
            }
        }
        return new InputValue(ValueKind.UNKNOWN, Optional.empty());
    }

    private static InputValue literal(ValueKind kind, String text) {
        return new InputValue(kind, Optional.of(text));
    }
}
