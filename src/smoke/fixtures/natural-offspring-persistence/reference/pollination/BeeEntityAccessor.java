package com.teamresourceful.resourcefulbees.mixin.common;

public interface BeeEntityAccessor {
    int getRemainingCooldownBeforeLocatingNewFlower();
    void setRemainingCooldownBeforeLocatingNewFlower(int ticks);
}
