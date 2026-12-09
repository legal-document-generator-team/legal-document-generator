package com.cceased.legaldocuments.document;

/** Perturbs the model substitute while leaving the source and expectations fixed. */
enum D01GoldenNoise {
    NONE, NO_SPACES, FULLWIDTH_DIGITS, FULLWIDTH_COMMAS, EXTRA_PUNCTUATION, OPTION_ALIAS, FABRICATED_QUOTE;

    String text(String value) {
        return switch (this) {
            case NO_SPACES -> value.replaceAll("(?U)\\s", "");
            case FULLWIDTH_DIGITS -> value.chars().collect(StringBuilder::new,
                    (out, code) -> out.append((char) (code >= '0' && code <= '9' ? '０' + code - '0' : code)),
                    StringBuilder::append).toString();
            case FULLWIDTH_COMMAS -> value.replace(',', '，');
            case EXTRA_PUNCTUATION -> "【" + value + "】";
            default -> value;
        };
    }
}
