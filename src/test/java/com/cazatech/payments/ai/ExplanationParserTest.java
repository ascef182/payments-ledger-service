package com.cazatech.payments.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ExplanationParserTest {

    private static final String VALID = """
            {"summary": "The provider charged 25.00 USD and the ledger recorded 30.00 USD.",
             "likelyCause": "UNKNOWN",
             "suggestedActions": ["Compare the payment in the Stripe dashboard."],
             "confidence": "LOW"}
            """;

    @Test
    void parsesAValidAnswer() {
        Explanation e = ExplanationParser.parse(VALID);

        assertThat(e.likelyCause()).isEqualTo(Explanation.LikelyCause.UNKNOWN);
        assertThat(e.confidence()).isEqualTo(Explanation.Confidence.LOW);
        assertThat(e.suggestedActions()).hasSize(1);
    }

    @Test
    void rejectsTextThatIsNotExactlyOneJsonObject() {
        assertRejected("```json\n" + VALID + "```");
        assertRejected("Sure! " + VALID);
        assertRejected("not json at all");
        assertRejected("   ");
        assertThatThrownBy(() -> ExplanationParser.parse(null)).isInstanceOf(InvalidExplanationException.class);
    }

    @Test
    void rejectsUnknownFieldsAndUnknownCauses() {
        assertRejected(VALID.replace("\"confidence\"", "\"score\": 0.9, \"confidence\""));
        assertRejected(VALID.replace("UNKNOWN", "SOMETHING_ELSE"));
    }

    @Test
    void rejectsMissingOrOutOfRangeValues() {
        assertRejected(VALID.replace("\"confidence\": \"LOW\"", "\"confidence\": \"CERTAIN\""));
        assertRejected("{\"summary\": \"x\", \"likelyCause\": \"UNKNOWN\", \"suggestedActions\": [\"a\"]}");
        assertRejected("{\"summary\": \" \", \"likelyCause\": \"UNKNOWN\", \"suggestedActions\": [\"a\"], \"confidence\": \"LOW\"}");
        assertRejected("{\"summary\": \"x\", \"likelyCause\": \"UNKNOWN\", \"suggestedActions\": [], \"confidence\": \"LOW\"}");
        assertRejected("{\"summary\": \"x\", \"likelyCause\": \"UNKNOWN\", \"suggestedActions\": [\"a\",\"b\",\"c\",\"d\",\"e\",\"f\"], \"confidence\": \"LOW\"}");
        assertRejected("{\"summary\": \"x\", \"likelyCause\": \"UNKNOWN\", \"suggestedActions\": [\"\"], \"confidence\": \"LOW\"}");
        assertRejected("{\"summary\": \"" + "s".repeat(ExplanationParser.MAX_SUMMARY + 1)
                + "\", \"likelyCause\": \"UNKNOWN\", \"suggestedActions\": [\"a\"], \"confidence\": \"LOW\"}");
    }

    private static void assertRejected(String text) {
        assertThatThrownBy(() -> ExplanationParser.parse(text)).isInstanceOf(InvalidExplanationException.class);
    }
}
