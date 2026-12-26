package org.enthusia.events.event;

import java.util.ArrayList;
import java.util.List;

/**
 * Shape of the BedWars pop-up tower: a hollow 3x3 shaft with a ladder inside,
 * a doorway facing the buyer and a 5x5 lookout on top. Cells are relative to
 * the placed chest and ordered bottom to top.
 */
final class PopupTower {

    static final int PLATFORM_HEIGHT = 5;
    private static final int DOOR_HEIGHT = 2;

    enum Part { WALL, LADDER }

    /** {@code back} points away from the buyer, {@code right} to their right-hand side. */
    record Cell(int right, int up, int back, Part part) {
    }

    private PopupTower() {
    }

    static List<Cell> cells() {
        List<Cell> cells = new ArrayList<>();
        for (int up = 0; up < PLATFORM_HEIGHT; up++) {
            addLayer(cells, up, 1);
        }
        addLayer(cells, PLATFORM_HEIGHT, 2);
        for (int right = -2; right <= 2; right++) {
            for (int back = -2; back <= 2; back++) {
                boolean edge = Math.max(Math.abs(right), Math.abs(back)) == 2;
                if (edge && (right + back) % 2 == 0) {
                    cells.add(new Cell(right, PLATFORM_HEIGHT + 1, back, Part.WALL));
                }
            }
        }
        return cells;
    }

    private static void addLayer(List<Cell> cells, int up, int radius) {
        for (int right = -radius; right <= radius; right++) {
            for (int back = -radius; back <= radius; back++) {
                boolean shaft = right == 0 && back == 0;
                boolean doorway = right == 0 && back == -1 && up < DOOR_HEIGHT;
                if (!shaft && !doorway) {
                    cells.add(new Cell(right, up, back, Part.WALL));
                }
            }
        }
        cells.add(new Cell(0, up, 0, Part.LADDER));
    }
}
