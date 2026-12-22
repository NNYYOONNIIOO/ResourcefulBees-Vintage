package com.teamresourceful.resourcefulbees.compat.crafttweaker;

import crafttweaker.annotations.ZenRegister;
import crafttweaker.api.data.DataString;
import crafttweaker.api.data.IData;
import crafttweaker.api.item.IItemStack;
import stanhebben.zenscript.annotations.ZenCaster;
import stanhebben.zenscript.annotations.ZenExpansion;

/** Allow bracket expressions in nested IData literals; the recipe tuple supplies the amount. */
@ZenRegister
@ZenExpansion("crafttweaker.item.IItemStack")
public final class ItemStackData {
    private ItemStackData() {}

    @ZenCaster
    public static IData asData(IItemStack stack) {
        String id = stack.getDefinition().getId();
        int meta = stack.getDamage();
        if (meta < 0 || meta >= 32767) throw new IllegalArgumentException("Expected concrete metadata for " + id);
        return new DataString(meta == 0 ? id : id + "/meta/" + meta);
    }
}
