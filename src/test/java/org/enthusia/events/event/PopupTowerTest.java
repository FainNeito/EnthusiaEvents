package org.enthusia.events.event;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PopupTowerTest {

    private final List<PopupTower.Cell> cells = PopupTower.cells();

    @Test
    void noCellIsBuiltTwice() {
        assertEquals(cells.size(), new HashSet<>(cells.stream()
                .map(cell -> List.of(cell.right(), cell.up(), cell.back())).toList()).size());
    }

    @Test
    void theLadderRunsFromTheGroundThroughThePlatformWithAWallBehindEveryRung() {
        for (int up = 0; up <= PopupTower.PLATFORM_HEIGHT; up++) {
            assertTrue(cells.contains(new PopupTower.Cell(0, up, 0, PopupTower.Part.LADDER)));
            assertTrue(cells.contains(new PopupTower.Cell(0, up, 1, PopupTower.Part.WALL)));
        }
    }

    @Test
    void theDoorwayFacingTheBuyerIsTwoBlocksHighAndTheHatchIsOpen() {
        for (PopupTower.Cell cell : cells) {
            assertFalse(cell.right() == 0 && cell.back() == -1 && cell.up() < 2);
            assertFalse(cell.right() == 0 && cell.back() == 0 && cell.up() > PopupTower.PLATFORM_HEIGHT);
        }
    }
}
