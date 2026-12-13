package com.rinkynooble.shaderscompanion.client.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.rinkynooble.shaderscompanion.far.CapturedSection;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StateIdsTest {
    @Test
    void idsStayWhatTheyWereWrittenAs() {
        BlockState log = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        StateIds ids = new StateIds();
        int stone = ids.id(Blocks.STONE.defaultBlockState());
        int logId = ids.id(log);
        assertEquals(StateIds.AIR, ids.id(Blocks.CAVE_AIR.defaultBlockState()));
        List<String> file = new ArrayList<>(ids.unsaved());
        ids.markSaved(file.size());
        assertEquals(List.of(), ids.unsaved());

        StateIds later = new StateIds();
        later.load(file);
        assertEquals(stone, later.id(Blocks.STONE.defaultBlockState()));
        assertEquals(logId, later.id(log));
        assertEquals(file.size(), later.id(Blocks.DIRT.defaultBlockState()));
        assertEquals(List.of("minecraft:dirt"), later.unsaved());
    }

    @Test
    void whatAModTookWithIt() {
        StateIds ids = new StateIds();
        ids.load(List.of("#unknown", "minecraft:air", "gonemod:flower", "minecraft:oak_log[axis=x,wood=old]", "minecraft:dirt", "not a block!"));
        assertEquals(2, ids.gone);
        assertNull(ids.state(2));
        assertEquals(Blocks.OAK_LOG.defaultBlockState(), ids.state(3), "its properties changed, the block is there");
        assertEquals(Blocks.DIRT.defaultBlockState(), ids.state(4));
        assertEquals(6, ids.id(Blocks.STONE.defaultBlockState()), "no id is used twice");
    }

    @Test
    void blocksThatAreGoneCountAsAir(@TempDir Path folder) throws IOException {
        TestStore store = new TestStore(folder);
        CapturedSection section = TestStore.section(0, 2, 0, Blocks.GRANITE, 1);
        store.ingest(section);
        store.nodes.close();
        Path file = folder.resolve("states.txt");
        Files.writeString(file, Files.readString(file).replace("minecraft:granite", "gonemod:rock"));
        store.open();
        int gone = store.stateLines().indexOf("gonemod:rock");
        assertEquals(store.nodes.flags(StateIds.AIR), store.nodes.flags(gone) & (FarNodes.OPEN | FarNodes.CLEAR));
        assertEquals(0, store.nodes.flags(gone) & (FarNodes.OPAQUE | FarNodes.SHEER | FarNodes.WATER));
        // Built again, the coarser levels have air in its place
        store.ingest(TestStore.section(1, 2, 0, Blocks.STONE, 2), TestStore.section(0, 2, 0, Blocks.GRANITE, 3));
        store.pass(30);
        assertEquals(Blocks.GRANITE.defaultBlockState(), store.at(1, 4, 36, 4));
    }
}
