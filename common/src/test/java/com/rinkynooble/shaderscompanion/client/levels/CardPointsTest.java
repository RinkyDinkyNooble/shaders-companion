package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.rinkynooble.shaderscompanion.client.levels.CardPoints.Kind;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Names as drivers report them. The wanted points are comparisons with an RTX 5050 (100), and may be off by a third. */
class CardPointsTest {
    private static CardPoints.Found of(String renderer) {
        return CardPoints.of(renderer, Map.of());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            NVIDIA GeForce RTX 5050/PCIe/SSE2             | 100 | DESKTOP
            NVIDIA GeForce RTX 5060 Ti/PCIe/SSE2          | 155 | DESKTOP
            NVIDIA GeForce RTX 5090/PCIe/SSE2             | 420 | DESKTOP
            NVIDIA GeForce RTX 4060/PCIe/SSE2             | 106 | DESKTOP
            NVIDIA GeForce RTX 4070 SUPER/PCIe/SSE2       | 200 | DESKTOP
            NVIDIA GeForce RTX 4070 Ti SUPER/PCIe/SSE2    | 235 | DESKTOP
            NVIDIA GeForce RTX 4090/PCIe/SSE2             | 345 | DESKTOP
            NVIDIA GeForce RTX 3060/PCIe/SSE2             | 92  | DESKTOP
            NVIDIA GeForce RTX 3060 Ti/PCIe/SSE2          | 118 | DESKTOP
            NVIDIA GeForce RTX 3080/PCIe/SSE2             | 175 | DESKTOP
            GeForce RTX 2070 SUPER/PCIe/SSE2              | 105 | DESKTOP
            GeForce GTX 1660 SUPER/PCIe/SSE2              | 68  | DESKTOP
            NVIDIA GeForce GTX 1650/PCIe/SSE2             | 40  | DESKTOP
            GeForce GTX 1060 6GB/PCIe/SSE2                | 53  | DESKTOP
            GeForce GTX 1050 Ti/PCIe/SSE2                 | 29  | DESKTOP
            NVIDIA GeForce GTX 1080 Ti/PCIe/SSE2          | 112 | DESKTOP
            GeForce GTX 970/PCIe/SSE2                     | 50  | DESKTOP
            NVIDIA GeForce GTX 750 Ti/PCIe/SSE2           | 20  | DESKTOP
            NVIDIA GeForce GT 1030/PCIe/SSE2              | 12  | DESKTOP
            NVIDIA GeForce GT 710/PCIe/SSE2               | 4   | DESKTOP
            NVIDIA TITAN X (Pascal)/PCIe/SSE2             | 108 | DESKTOP
            Quadro P2000/PCIe/SSE2                        | 35  | DESKTOP
            NVIDIA RTX A2000 12GB/PCIe/SSE2               | 72  | DESKTOP
            NVIDIA RTX 4000 Ada Generation/PCIe/SSE2      | 170 | DESKTOP
            NVIDIA GeForce RTX 4060 Laptop GPU/PCIe/SSE2  | 80  | LAPTOP
            NVIDIA GeForce RTX 3050 6GB Laptop GPU/PCIe/SSE2 | 52 | LAPTOP
            GeForce GTX 1060 with Max-Q Design/PCIe/SSE2  | 39  | LAPTOP
            NVIDIA GeForce GTX 960M/PCIe/SSE2             | 21  | LAPTOP
            NVIDIA GeForce MX450/PCIe/SSE2                | 25  | LAPTOP
            GeForce 940MX/PCIe/SSE2                       | 9   | LAPTOP
            AMD Radeon RX 9070 XT                         | 240 | DESKTOP
            AMD Radeon RX 9060 XT                         | 140 | DESKTOP
            AMD Radeon RX 7900 XTX                        | 285 | DESKTOP
            AMD Radeon RX 7800 XT                         | 190 | DESKTOP
            AMD Radeon RX 7600                            | 107 | DESKTOP
            AMD Radeon RX 6700 XT                         | 125 | DESKTOP
            AMD Radeon RX 6600                            | 85  | DESKTOP
            AMD Radeon RX 6500 XT                         | 48  | DESKTOP
            AMD Radeon RX 5700 XT                         | 98  | DESKTOP
            Radeon RX 580 Series                          | 51  | DESKTOP
            Radeon (TM) RX 480 Graphics                   | 47  | DESKTOP
            Radeon RX Vega                                | 74  | DESKTOP
            AMD Radeon VII                                | 100 | DESKTOP
            AMD Radeon (TM) R9 380 Series                 | 34  | DESKTOP
            AMD Radeon HD 7700 Series                     | 12  | DESKTOP
            AMD Radeon Pro W6800                          | 160 | DESKTOP
            AMD Radeon RX 6800M                           | 118 | LAPTOP
            AMD Radeon RX 7600M XT                        | 88  | LAPTOP
            Intel(R) Arc(TM) A770 Graphics                | 100 | DESKTOP
            Intel(R) Arc(TM) B580 Graphics                | 130 | DESKTOP
            Intel(R) Arc(TM) A370M Graphics               | 27  | LAPTOP
            """)
    void cardsOfTheirOwn(String renderer, double points, Kind kind) {
        CardPoints.Found found = of(renderer);
        assertEquals(kind, found.kind());
        assertEquals(points, found.points(), points / 3);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Intel(R) UHD Graphics 620", "Intel(R) UHD Graphics", "Intel(R) HD Graphics 520", "Intel(R) Iris(R) Xe Graphics",
            "Intel(R) UHD Graphics 770", "Intel(R) Graphics", "Mesa Intel(R) UHD Graphics 620 (KBL GT2)",
            "Mesa DRI Intel(R) HD Graphics 520 (SKL GT2)", "AMD Radeon(TM) Graphics", "AMD Radeon 780M Graphics",
            "AMD Radeon(TM) 610M", "AMD Radeon(TM) Vega 8 Graphics", "AMD Radeon(TM) RX Vega 11 Graphics", "AMD Radeon(TM) R7 Graphics",
            "AMD Radeon Graphics (radeonsi, renoir, LLVM 15.0.7, DRM 3.49, 6.2.0-26-generic)",
            "AMD Custom GPU 0405 (radeonsi, vangogh, LLVM 16.0.6, DRM 3.54, 6.1.52-valve16)", "Intel(R) Arc(TM) Graphics",
            "Intel(R) HD Graphics 4000", "Qualcomm(R) Adreno(TM) X1-85 GPU"})
    void builtInGraphicsAreWeak(String renderer) {
        CardPoints.Found found = of(renderer);
        assertEquals(Kind.BUILT_IN, found.kind());
        assertTrue(found.points() >= 2 && found.points() <= 25, renderer + ": " + found.points());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            AMD Radeon RX 6700 XT (radeonsi, navi22, LLVM 15.0.7, DRM 3.54, 6.5.0-14-generic) | AMD Radeon RX 6700 XT
            Radeon RX 580 Series (POLARIS10, DRM 3.35.0, 5.4.0-42-generic, LLVM 10.0.0)        | Radeon RX 580 Series
            Mesa Intel(R) Arc(tm) A770 Graphics (DG2)                                         | Intel Arc A770 Graphics
            zink Vulkan 1.3(NVIDIA GeForce RTX 3060 (NVIDIA_PROPRIETARY))                     | NVIDIA GeForce RTX 3060
            D3D12 (NVIDIA GeForce RTX 3070)                                                   | NVIDIA GeForce RTX 3070
            """)
    void linuxAndLayersCountAsTheCardBehindThem(String renderer, String card) {
        assertEquals(card, CardName.clean(renderer));
        assertEquals(of(card), of(renderer));
        assertTrue(of(card).points() > 40);
    }

    @ParameterizedTest
    @ValueSource(strings = {"llvmpipe (LLVM 15.0.7, 256 bits)", "GDI Generic", "Microsoft Basic Render Driver", "softpipe",
            "D3D12 (Microsoft Basic Render Driver)", "SVGA3D; build: RELEASE;  LLVM;"})
    void softwareIsZero(String renderer) {
        assertEquals(new CardPoints.Found(0, Kind.SOFTWARE), of(renderer));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "NV136", "Mali-G78", "Some Future Card 9000", "NVIDIA Graphics Device", "AMD Radeon RX 10070 XT",
            "AMD NAVI21 (DRM 3.42.0, 5.15.0, LLVM 13.0.0)"})
    void unknownStaysUnknown(String renderer) {
        assertEquals(Kind.UNKNOWN, of(renderer).kind());
    }

    @Test
    void noNameIsUnknown() {
        assertEquals(Kind.UNKNOWN, of(null).kind());
    }

    @Test
    void newerGenerationsAreEstimated() {
        assertTrue(of("NVIDIA GeForce RTX 6060/PCIe/SSE2").points() > of("NVIDIA GeForce RTX 5060/PCIe/SSE2").points());
        assertTrue(of("NVIDIA GeForce RTX 6060/PCIe/SSE2").points() < of("NVIDIA GeForce RTX 6070/PCIe/SSE2").points());
    }

    @Test
    void veryOldNumbersAreNotNewOnes() {
        assertTrue(of("GeForce 8800 GT/PCIe/SSE2").points() < 5);
    }

    @Test
    void theFileNamesExceptions() {
        Map<String, Double> cards = Map.of("Radeon 780M", 30.0, "RTX 3060", 95.0, "Ryzen 7 5700G", 11.0);
        assertEquals(new CardPoints.Found(30, Kind.NAMED_IN_FILE), CardPoints.of("AMD Radeon 780M Graphics", cards));
        assertEquals(new CardPoints.Found(95, Kind.NAMED_IN_FILE), CardPoints.of("NVIDIA GeForce RTX 3060/PCIe/SSE2", cards));
        assertEquals(Kind.DESKTOP, CardPoints.of("NVIDIA GeForce RTX 3060 Ti/PCIe/SSE2", cards).kind());
        assertEquals(Kind.LAPTOP, CardPoints.of("NVIDIA GeForce RTX 3060 Laptop GPU/PCIe/SSE2", cards).kind());
        assertEquals(new CardPoints.Found(11, Kind.NAMED_IN_FILE), CardPoints.of("AMD Radeon Graphics, AMD Ryzen 7 5700G", cards));
    }

    @Test
    void driverVersionsDoNotChangeTheName() {
        assertEquals(CardName.clean("AMD Radeon RX 6800 (radeonsi, navi21, LLVM 15.0.7, DRM 3.49, 6.2.0)"),
                CardName.clean("AMD Radeon RX 6800 (radeonsi, navi21, LLVM 17.0.6, DRM 3.57, 6.9.3)"));
        assertEquals("AMD Ryzen 7 5700G", CardName.cleanProcessor("16x AMD Ryzen 7 5700G with Radeon Graphics"));
        assertEquals("AMD Ryzen 9 7950X", CardName.cleanProcessor("32x AMD Ryzen 9 7950X 16-Core Processor"));
    }
}
