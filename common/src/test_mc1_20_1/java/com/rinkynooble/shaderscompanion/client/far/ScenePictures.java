package com.rinkynooble.shaderscompanion.client.far;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import javax.imageio.ImageIO;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.system.MemoryUtil;

/**
 * {@link FarScene}'s pictures and what is wrong with them. The reference, {@code far-scene.bin} in the test resources, holds
 * the mean of every 16 x 16 pixels of each picture, since every graphics card rounds its own way.
 */
final class ScenePictures {
    static final int FAR_RANGE = 480;
    private static final String REFERENCE = "far-scene.bin";
    private static final int TILE = 16;
    /** Means that are further off than this, of 255, are another picture. */
    private static final int TOLERANCE = 4;
    private static final int MOST_ERRORS = 8;
    /** The planes of the layers' depth, the same for every camera of the scene. */
    private static final float NEAR = FarRenderer.depthNear(new FarCamera(0, 0, 0, 1, FAR_RANGE, FarScene.RENDER_DISTANCE, true, 0, 0));
    private static final float FAR = FarRenderer.depthFar(new FarCamera(0, 0, 0, 1, FAR_RANGE, FarScene.RENDER_DISTANCE, true, 0, 0));

    private final Set<String> failures = new LinkedHashSet<>();

    /** A texture's content. */
    record Picture(int width, int height, int channels, int bytesPerChannel, byte[] data) {
        /** A channel of a pixel, 0 to 255; the layers' depths as the distance they stand for, of the far range. */
        private int at(int x, int y, int channel) {
            int at = ((y * width + x) * channels + channel) * bytesPerChannel;
            if (bytesPerChannel < 4) {
                return data[at + bytesPerChannel - 1] & 0xFF;
            }
            float value = ByteBuffer.wrap(data, at, 4).order(ByteOrder.LITTLE_ENDIAN).getFloat();
            if (channels == 2 && value > 0) {
                value = 2 * FAR * NEAR / (FAR + NEAR - (2 * value - 1) * (FAR - NEAR)) / FAR_RANGE;
            }
            return Math.max(0, Math.min(255, Math.round(255 * value)));
        }

        private byte[] tiles() {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            for (int ty = 0; ty < height; ty += TILE) {
                for (int tx = 0; tx < width; tx += TILE) {
                    int right = Math.min(width, tx + TILE);
                    int top = Math.min(height, ty + TILE);
                    for (int c = 0; c < channels; c++) {
                        int sum = 0;
                        for (int y = ty; y < top; y++) {
                            for (int x = tx; x < right; x++) {
                                sum += at(x, y, c);
                            }
                        }
                        out.write(sum / ((right - tx) * (top - ty)));
                    }
                }
            }
            return out.toByteArray();
        }

        void writePng(Path file) throws IOException {
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int red = at(x, y, 0);
                    int green = channels > 1 ? at(x, y, 1) : red;
                    image.setRGB(x, height - 1 - y, red << 16 | green << 8 | (channels > 2 ? at(x, y, 2) : channels > 1 ? 0 : red));
                }
            }
            ImageIO.write(image, "png", file.toFile());
        }
    }

    static Picture read(int texture, int format, int type, int channels, int bytesPerChannel) {
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        int width = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_WIDTH);
        int height = GL11C.glGetTexLevelParameteri(GL11C.GL_TEXTURE_2D, 0, GL11C.GL_TEXTURE_HEIGHT);
        GL11C.glPixelStorei(GL11C.GL_PACK_ALIGNMENT, 1);
        ByteBuffer memory = MemoryUtil.memAlloc(width * height * channels * bytesPerChannel);
        try {
            GL11C.glGetTexImage(GL11C.GL_TEXTURE_2D, 0, format, type, memory);
            byte[] data = new byte[memory.remaining()];
            memory.get(data);
            return new Picture(width, height, channels, bytesPerChannel, data);
        } finally {
            MemoryUtil.memFree(memory);
        }
    }

    void fail(String what) {
        failures.add(what);
    }

    void noErrors(String where) {
        for (int i = 0; i < MOST_ERRORS; i++) {
            int error = GL11C.glGetError();
            if (error == GL11C.GL_NO_ERROR) {
                return;
            }
            fail("GL error 0x" + Integer.toHexString(error) + " in " + where);
        }
    }

    /** The pictures are the same to the byte. */
    void same(String what, Map<String, Picture> expected, Map<String, Picture> actual) {
        List<String> wrong = new ArrayList<>();
        expected.forEach((name, picture) -> {
            Picture other = actual.get(name);
            if (other == null || other.data.length != picture.data.length) {
                wrong.add(name + (other == null ? " is missing" : " has another size"));
            } else if (!Arrays.equals(picture.data, other.data)) {
                int bytes = 0;
                for (int i = 0; i < picture.data.length; i++) {
                    bytes += picture.data[i] != other.data[i] ? 1 : 0;
                }
                wrong.add(name + " (" + bytes + " of " + picture.data.length + " bytes)");
            }
        });
        System.out.println((wrong.isEmpty() ? "same       " : "DIFFERENT  ") + what + (wrong.isEmpty() ? "" : ": " + String.join(", ", wrong)));
        if (!wrong.isEmpty()) {
            fail("different " + what);
        }
    }

    static void saveReference(Map<String, Picture> pictures, Path folder) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(out)) {
            for (Picture picture : pictures.values()) {
                deflater.write(picture.tiles());
            }
        }
        Files.write(folder.resolve(REFERENCE), out.toByteArray());
        System.out.println("Look at the pictures, then copy " + folder.resolve(REFERENCE) + " to the test resources");
    }

    void compareWithReference(Map<String, Picture> pictures) throws IOException {
        byte[] reference;
        try (InputStream in = ScenePictures.class.getResourceAsStream("/" + REFERENCE)) {
            if (in == null) {
                fail("there is no reference");
                return;
            }
            reference = new InflaterInputStream(new ByteArrayInputStream(in.readAllBytes())).readAllBytes();
        }
        int at = 0;
        for (Map.Entry<String, Picture> entry : pictures.entrySet()) {
            byte[] tiles = entry.getValue().tiles();
            int off = 0;
            int most = 0;
            for (int i = 0; i < tiles.length && at + i < reference.length; i++) {
                int difference = Math.abs((tiles[i] & 0xFF) - (reference[at + i] & 0xFF));
                off += difference > TOLERANCE ? 1 : 0;
                most = Math.max(most, difference);
            }
            at += tiles.length;
            System.out.printf("%s%s: %d of %d means off by more than %d, the most by %d%n", off == 0 ? "reference  " : "CHANGED    ", entry.getKey(), off, tiles.length,
                    TOLERANCE, most);
            if (off > 0) {
                fail(entry.getKey() + " isn't as in the reference");
            }
        }
        if (at != reference.length) {
            fail("the reference is of other pictures");
        }
    }

    /** Keeps the pictures in a new folder, or compares them byte for byte with those kept there. */
    void compareWithKept(Map<String, Picture> pictures, Path folder) throws IOException {
        boolean first = !Files.isDirectory(folder);
        Files.createDirectories(folder);
        Map<String, Picture> kept = new TreeMap<>();
        for (Map.Entry<String, Picture> entry : pictures.entrySet()) {
            Path file = folder.resolve(entry.getKey() + ".raw");
            Picture picture = entry.getValue();
            if (first) {
                Files.write(file, picture.data);
            } else {
                kept.put(entry.getKey(), new Picture(picture.width, picture.height, picture.channels, picture.bytesPerChannel, Files.readAllBytes(file)));
            }
        }
        if (first) {
            System.out.println("kept in " + folder);
        } else {
            same("from those in " + folder, kept, pictures);
        }
    }

    /** Says what failed; whether nothing did. */
    boolean report() {
        failures.forEach(failure -> System.out.println("FAILED: " + failure));
        System.out.println(failures.isEmpty() ? "All as it should be" : failures.size() + " things are wrong");
        return failures.isEmpty();
    }
}
