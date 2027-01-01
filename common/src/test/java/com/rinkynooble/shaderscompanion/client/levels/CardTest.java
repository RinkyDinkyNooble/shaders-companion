package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.levels.Card.Basis;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Names as drivers tell them. */
class CardTest {
    private static final Map<String, CardSpecs> TABLE = CardSpecs.table();

    private static Hardware driver(String renderer, int cores, int memoryMb, boolean whole) {
        return new Hardware(renderer, CardName.clean(renderer), cores, memoryMb, whole, true);
    }

    private static Card of(String renderer) {
        return Card.of(driver(renderer, 0, 0, false), TABLE, Map.of());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            NVIDIA GeForce RTX 5050/PCIe/SSE2                | GeForce RTX 5050
            GeForce RTX 2070 SUPER/PCIe/SSE2                 | GeForce RTX 2070 SUPER
            NVIDIA GeForce RTX 4070 Ti SUPER/PCIe/SSE2       | GeForce RTX 4070 Ti SUPER
            NVIDIA GeForce RTX 3060 12GB/PCIe/SSE2           | GeForce RTX 3060
            NVIDIA GeForce RTX 3060 Laptop GPU/PCIe/SSE2     | GeForce RTX 3060 Laptop GPU
            NVIDIA GeForce RTX 3050 4GB Laptop GPU/PCIe/SSE2 | GeForce RTX 3050 Laptop GPU
            NVIDIA GeForce RTX 3050 6GB Laptop GPU/PCIe/SSE2 | GeForce RTX 3050 6GB Laptop GPU
            GeForce GTX 1060 with Max-Q Design/PCIe/SSE2     | GeForce GTX 1060 Max-Q
            GeForce GTX 1060 3GB/PCIe/SSE2                   | GeForce GTX 1060 3GB
            NVIDIA TITAN X (Pascal)/PCIe/SSE2                | TITAN X (Pascal)
            GeForce 940MX/PCIe/SSE2                          | GeForce 940MX
            AMD Radeon RX 7900 XTX                           | Radeon RX 7900 XTX
            Radeon RX 580 Series                             | Radeon RX 580
            Radeon (TM) RX 480 Graphics                      | Radeon RX 480
            AMD Radeon RX 6700 XT (radeonsi, navi22, LLVM 15.0.7, DRM 3.54, 6.5.0-14-generic) | Radeon RX 6700 XT
            AMD Radeon RX 7600M XT                           | Radeon RX 7600M XT
            AMD Radeon(TM) RX Vega 11 Graphics               | Radeon RX Vega 11
            AMD Radeon(TM) Vega 8 Graphics                   | Radeon Vega 8
            Radeon RX Vega                                   | Radeon RX Vega
            AMD Radeon 780M Graphics                         | Radeon 780M
            AMD Radeon(TM) Graphics                          | Radeon Graphics
            AMD Radeon Graphics (radeonsi, renoir, LLVM 15.0.7, DRM 3.49, 6.2.0-26-generic) | Radeon Graphics
            AMD Custom GPU 0405 (radeonsi, vangogh, LLVM 16.0.6, DRM 3.54, 6.1.52-valve16) | AMD Custom GPU 0405
            Intel(R) Arc(TM) A770 Graphics                   | Arc A770
            Mesa Intel(R) Arc(tm) A770 Graphics (DG2)        | Arc A770
            Intel(R) Arc(TM) A370M Graphics                  | Arc A370M
            Intel(R) Arc(TM) Graphics                        | Intel Arc Graphics
            Intel(R) Arc(TM) 140V GPU (16GB)                 | Intel Arc 140V
            Intel(R) UHD Graphics                            | Intel UHD Graphics
            Intel(R) UHD Graphics 770                        | Intel UHD Graphics 770
            Mesa DRI Intel(R) HD Graphics 520 (SKL GT2)      | Intel HD Graphics 520
            Intel(R) Iris(R) Xe Graphics                     | Intel Iris Xe Graphics
            Intel(R) Graphics                                | Intel Graphics
            D3D12 (NVIDIA GeForce RTX 3070)                  | GeForce RTX 3070
            zink Vulkan 1.3(NVIDIA GeForce RTX 3060 (NVIDIA_PROPRIETARY)) | GeForce RTX 3060
            """)
    void theTableHasTheCard(String renderer, String line) {
        CardSpecs specs = CardSpecs.of(renderer, TABLE);
        assertNotNull(specs, renderer);
        assertEquals(line, specs.name());
        assertEquals(Basis.SPECS, of(renderer).basis());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "NV136", "Mali-G78", "Some Future Card 9000", "NVIDIA Graphics Device", "AMD Radeon RX 10070 XT", "NVIDIA GeForce RTX 6060/PCIe/SSE2",
            "NVIDIA GeForce RTX 3060 Super/PCIe/SSE2", "NVIDIA RTX 4000 Ada Generation/PCIe/SSE2", "AMD Radeon Pro W6800", "Intel(R) Arc(TM) Pro A60 Graphics",
            "AMD NAVI21 (DRM 3.42.0, 5.15.0, LLVM 13.0.0)"})
    void anotherCardsLineIsNeverTaken(String renderer) {
        assertNull(CardSpecs.of(renderer, TABLE));
        assertEquals(Basis.UNKNOWN, of(renderer).basis());
    }

    @Test
    void noNameIsUnknown() {
        assertEquals(Basis.UNKNOWN, Card.of(new Hardware("", CardName.clean(null), 0, 0, false, true), TABLE, Map.of()).basis());
    }

    @Test
    void everyLineIsFoundByItsOwnName() {
        assertTrue(TABLE.size() > 250);
        for (CardSpecs specs : TABLE.values()) {
            assertEquals(specs, CardSpecs.of(specs.name(), TABLE));
            assertTrue(specs.cores() >= 48 && specs.cores() <= 40_000 && specs.clockMhz() >= 500 && specs.clockMhz() <= 4000, specs::toString);
        }
    }

    @Test
    void pointsAreCoresTimesClock() {
        assertEquals(100, of("NVIDIA GeForce RTX 5050/PCIe/SSE2").points(), 0.001);
        assertEquals(100.0 * 3072 * 2460 / (2560 * 2572), of("NVIDIA GeForce RTX 4060/PCIe/SSE2").points(), 0.001);
        // Half the memory it takes: half the points
        assertEquals(100.0 * 896 * 1200 / (2560 * 2572) / 2, of("Radeon RX 460 Graphics").points(), 0.001);
        // Shared memory counts as 2 GB, whatever the driver tells
        double shared = 100.0 * 768 * 2900 / (2560 * 2572) / 2;
        assertEquals(shared, of("AMD Radeon 780M Graphics").points(), 0.001);
        Card card = Card.of(driver("AMD Radeon 780M Graphics", 0, 400, false), TABLE, Map.of());
        assertEquals(shared, card.points(), 0.001);
        assertEquals(0, card.memoryMb());
    }

    @Test
    void theDriversMemoryCounts() {
        // The whole of it is told: a GTX 1050 with 4 GB has none too few, one with 1 GB has a quarter of the points
        String card = "GeForce GTX 1050/PCIe/SSE2";
        double full = 100.0 * 640 * 1455 / (2560 * 2572);
        assertEquals(full, Card.of(driver(card, 640, 4096, true), TABLE, Map.of()).points(), 0.001);
        assertEquals(full / 4, Card.of(driver(card, 640, 1024, true), TABLE, Map.of()).points(), 0.001);
        // Only what is free is told: never less than the card has
        assertEquals(8000, Card.of(driver("Radeon RX 580 Series", 0, 8000, false), TABLE, Map.of()).memoryMb());
        assertEquals(4096, Card.of(driver("Radeon RX 580 Series", 0, 1500, false), TABLE, Map.of()).memoryMb());
    }

    @Test
    void aCardTheTableDoesNotHave() {
        // The driver's cores, at the clock of cards the table doesn't have
        Card cores = Card.of(driver("NVIDIA GeForce RTX 6060/PCIe/SSE2", 5120, 12282, true), TABLE, Map.of());
        assertEquals(Basis.CORES, cores.basis());
        assertEquals(200.0 * 1500 / 2572, cores.points(), 0.001);
        // The memory alone
        Card memory = Card.of(driver("AMD Radeon RX 10070 XT", 0, 16000, false), TABLE, Map.of());
        assertEquals(Basis.MEMORY, memory.basis());
        assertEquals(54.7, memory.points(), 0.1);
        assertTrue(Card.of(driver("AMD Radeon 990M Graphics", 0, 512, false), TABLE, Map.of()).points() < 1);
    }

    @Test
    void theMemoryAloneGivesNoMoreThanTheWeakestCardWithIt() {
        for (CardSpecs specs : TABLE.values()) {
            if (specs.memoryMb() >= 6 * 1024) {
                double guess = Card.of(driver("Some Future Card 9000", 0, specs.memoryMb(), true), TABLE, Map.of()).points();
                assertTrue(guess <= of(specs.name()).points(), specs::toString);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"llvmpipe (LLVM 15.0.7, 256 bits)", "GDI Generic", "Microsoft Basic Render Driver", "softpipe",
            "D3D12 (Microsoft Basic Render Driver)", "SVGA3D; build: RELEASE;  LLVM;"})
    void softwareIsZero(String renderer) {
        assertEquals(Basis.SOFTWARE, of(renderer).basis());
        assertEquals(0, of(renderer).points());
    }

    @Test
    void theFileNamesExceptions() {
        Map<String, Double> cards = Map.of("Radeon 780M", 30.0, "RTX 3060", 95.0, "Ryzen 7 5700G", 11.0);
        assertEquals(new Card("AMD Radeon 780M Graphics", 30, Basis.LEVELS_FILE, 0), Card.of(driver("AMD Radeon 780M Graphics", 0, 0, false), TABLE, cards));
        assertEquals(new Card("NVIDIA GeForce RTX 3060", 95, Basis.LEVELS_FILE, 12282),
                Card.of(driver("NVIDIA GeForce RTX 3060/PCIe/SSE2", 3584, 12282, true), TABLE, cards));
        assertEquals(Basis.SPECS, Card.of(driver("NVIDIA GeForce RTX 3060 Ti/PCIe/SSE2", 0, 0, false), TABLE, cards).basis());
        assertEquals(Basis.SPECS, Card.of(driver("NVIDIA GeForce RTX 3060 Laptop GPU/PCIe/SSE2", 0, 0, false), TABLE, cards).basis());
        Hardware builtIn = new Hardware("AMD Radeon(TM) Graphics", "AMD Radeon Graphics, AMD Ryzen 7 5700G", 0, 0, false, true);
        assertEquals(11, Card.of(builtIn, TABLE, cards).points());
        assertEquals(Basis.SPECS, Card.of(builtIn, TABLE, Map.of()).basis());
    }

    @Test
    void driverVersionsDoNotChangeTheName() {
        assertEquals(CardName.clean("AMD Radeon RX 6800 (radeonsi, navi21, LLVM 15.0.7, DRM 3.49, 6.2.0)"),
                CardName.clean("AMD Radeon RX 6800 (radeonsi, navi21, LLVM 17.0.6, DRM 3.57, 6.9.3)"));
        assertEquals("AMD Ryzen 7 5700G", CardName.cleanProcessor("16x AMD Ryzen 7 5700G with Radeon Graphics"));
        assertEquals("AMD Ryzen 9 7950X", CardName.cleanProcessor("32x AMD Ryzen 9 7950X 16-Core Processor"));
    }
}
