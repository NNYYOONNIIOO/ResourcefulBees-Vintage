package com.teamresourceful.resourcefulbees.shelf;

import net.minecraft.util.IStringSerializable;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;

/** The 26.3 powered side-chain rules, in viewer-relative coordinates. Null denotes an unavailable shelf. */
final class ShelfChain {
    static final int MAX_LENGTH = 3;

    private ShelfChain() {}

    static List<Integer> members(IntFunction<Part> partAt) {
        if (partAt.apply(0) == null) return Collections.emptyList();
        List<Integer> result = new ArrayList<>(MAX_LENGTH);
        result.add(0);
        for (int step : new int[] {-1, 1}) {
            for (int distance = 1; distance < MAX_LENGTH && result.size() < MAX_LENGTH; distance++) {
                int offset = distance * step;
                Part part = partAt.apply(offset);
                if (part == null || !part.connected(-step)) break;
                result.add(step < 0 ? 0 : result.size(), offset);
                if (part != Part.CENTER) break;
            }
        }
        return result;
    }

    static void connect(IntFunction<Part> partAt, BiConsumer<Integer, Part> setPart) {
        Part left = partAt.apply(-1);
        Part right = partAt.apply(1);
        int leftSize = members(offset -> partAt.apply(offset - 1)).size();
        int rightSize = members(offset -> partAt.apply(offset + 1)).size();
        Part part = Part.UNCONNECTED;
        int length = 1;
        // Prefer the group to the viewer's left. Never split a group to make room.
        if (left != null && length + leftSize <= MAX_LENGTH) {
            setPart.accept(-1, left.withConnection(1, true));
            part = part.withConnection(-1, true);
            length += leftSize;
        }
        if (right != null && length + rightSize <= MAX_LENGTH) {
            setPart.accept(1, right.withConnection(-1, true));
            part = part.withConnection(1, true);
        }
        setPart.accept(0, part);
    }

    static void disconnect(IntFunction<Part> partAt, BiConsumer<Integer, Part> setPart) {
        Part left = partAt.apply(-1);
        Part right = partAt.apply(1);
        if (left != null) setPart.accept(-1, left.withConnection(1, false));
        if (right != null) setPart.accept(1, right.withConnection(-1, false));
    }

    enum Part implements IStringSerializable {
        UNCONNECTED("unconnected", 0), RIGHT("right", 1), LEFT("left", 2), CENTER("center", 3);

        private final String name;
        private final int links;

        Part(String name, int links) {
            this.name = name;
            this.links = links;
        }

        @Override public String getName() { return name; }

        private static int bit(int side) { return side < 0 ? 1 : 2; }
        boolean connected(int side) { return (links & bit(side)) != 0; }
        Part withConnection(int side, boolean linked) {
            return values()[linked ? links | bit(side) : links & ~bit(side)];
        }

        @Nullable static Part read(String name) {
            for (Part part : values()) if (part.name.equals(name)) return part;
            return null;
        }
    }
}
