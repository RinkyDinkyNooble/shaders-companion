package com.rinkynooble.shaderscompanion.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class TomlTest {
    @Test
    void readsWhatASettingsFileHolds() {
        Toml.Document file = Toml.parse("""
                \uFEFF#First line
                #Range: 1 ~ 6
                number = 1_000
                real=-2.5 # after a value
                on = true
                text = "a \\"quoted\\" \\\\ \\u00e9\\n"
                literal = 'C:\\games'
                list = ["a", 'b',
                    # inside
                    "c",
                ]
                empty = []

                #The section
                [far.share]
                \tradius = +64
                """.replace("\n", "\r\n"));
        assertEquals(List.of("number", "real", "on", "text", "literal", "list", "empty", "far.share.radius"), List.copyOf(file.values().keySet()));
        assertEquals(1000L, file.values().get("number"));
        assertEquals(-2.5, file.values().get("real"));
        assertEquals(true, file.values().get("on"));
        assertEquals("a \"quoted\" \\ é\n", file.values().get("text"));
        assertEquals("C:\\games", file.values().get("literal"));
        assertEquals(List.of("a", "b", "c"), file.values().get("list"));
        assertEquals(List.of(), file.values().get("empty"));
        assertEquals(64L, file.values().get("far.share.radius"));
        assertEquals(List.of("First line", "Range: 1 ~ 6"), file.comments().get("number"));
        assertEquals(List.of("The section"), file.comments().get("[far.share"));
    }

    @Test
    void whatItWritesItReads() {
        for (Object value : new Object[]{true, false, 0L, -12L, 0.25, "", "plain", "tab\tquote\"back\\slash\nend\r\b\f\u0001\u007f 世界", List.of(),
                List.of("a", "b, c", "]#"), List.of(1L, 2L)}) {
            assertEquals(value, Toml.parse("key = " + Toml.value(value)).values().get("key"));
        }
    }

    @Test
    void anythingElseThrowsWithItsLine() {
        for (String bad : new String[]{"key", "key =", "key = maybe", "key = \"open", "key = 'open", "key = [1, 2", "[open", "= 1", "key = 1 2", "key = \"\\u00", "key = \"\\uzzzz\""}) {
            String message = assertThrows(IllegalArgumentException.class, () -> Toml.parse("fine = 1\n" + bad + "\nfine = 2"), bad).getMessage();
            assertTrue(message.matches("line [23], column \\d+: .*"), bad + " -> " + message);
        }
    }

    private static void says(String expected, String text) {
        assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> Toml.parse(text)).getMessage());
    }

    @Test
    void aMistakeIsNamedWhereItIs() {
        says("line 3, column 5: maybe isn't a value (a text needs quotes around it)", "a = 1\nb = 2\nc = maybe");
        // A forgotten quote, with more quotes further on
        says("line 2, column 15: the quotes around this text aren't closed", "[farShare]\r\n\tlist = [\"a\", \"b]\r\n\tnext = \"c\"\r\n");
        says("line 1, column 8: a ] is missing at the end of this list", "list = [1, 2\n");
        says("line 1, column 1: a ] is missing after this section's name", "[farShare\nlist = []\n");
        says("line 1, column 9: a = is expected here, between enabled and its value", "enabled false");
        says("line 1, column 10: a value is expected here", "enabled =\nnext = 1");
        says("line 1, column 16: there is more on this line than a setting and its value", "enabled = true false");
    }
}
