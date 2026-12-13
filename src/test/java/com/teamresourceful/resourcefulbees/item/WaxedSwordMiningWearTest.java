package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.registry.WaxedToolContent;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.BeforeClass;
import org.junit.Test;

import static com.teamresourceful.resourcefulbees.item.WaxInteractionFixture.POS;
import static org.junit.Assert.*;

public class WaxedSwordMiningWearTest {
    private static final ResourceLocation SWORD_ID = new ResourceLocation("resourcefulbees", "waxed_sword");
    private static Item sword;

    @BeforeClass public static void bootstrap() {
        Bootstrap.register();
        if (!ForgeRegistries.ITEMS.containsKey(SWORD_ID)) {
            WaxedToolContent.register(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
        }
        sword = ForgeRegistries.ITEMS.getValue(SWORD_ID);
        assertNotNull(sword);
        assertEquals(SWORD_ID, sword.getRegistryName());
    }

    @Test public void predictedMiningDoesNotSpendDurabilityBeforeServerAcceptance() {
        WaxInteractionFixture client = new WaxInteractionFixture(Blocks.WEB.getDefaultState(), true);
        ItemStack stack = namedSword(4);
        assertTrue(sword.onBlockDestroyed(stack, client.world, client.state(), POS, client.player));
        assertNamedSword(stack, 4);
    }

    @Test public void acceptedServerMiningSpendsExactlyTwoAndKeepsTheSameNamedSword() {
        WaxInteractionFixture server = new WaxInteractionFixture(Blocks.WEB.getDefaultState());
        ItemStack stack = namedSword(4);
        assertTrue(sword.onBlockDestroyed(stack, server.world, server.state(), POS, server.player));
        assertNamedSword(stack, 6);
    }

    @Test public void serverDoesNotDamageTheSwordForZeroHardness() {
        WaxInteractionFixture server = new WaxInteractionFixture(Blocks.TORCH.getDefaultState());
        assertEquals(0F, server.state().getBlockHardness(server.world, POS), 0F);
        ItemStack stack = namedSword(4);
        assertTrue(sword.onBlockDestroyed(stack, server.world, server.state(), POS, server.player));
        assertNamedSword(stack, 4);
    }

    @Test public void meleeCallbackStillSpendsOnePoint() {
        WaxInteractionFixture attacker = new WaxInteractionFixture(Blocks.AIR.getDefaultState());
        WaxInteractionFixture target = new WaxInteractionFixture(Blocks.AIR.getDefaultState());
        ItemStack stack = namedSword(4);
        assertTrue(sword.hitEntity(stack, target.player, attacker.player));
        assertNamedSword(stack, 5);
    }

    private static ItemStack namedSword(int damage) {
        return new ItemStack(sword, 1, damage).setStackDisplayName("Wax sword wear witness");
    }

    private static void assertNamedSword(ItemStack stack, int damage) {
        assertSame(sword, stack.getItem());
        assertEquals(1, stack.getCount());
        assertEquals(128, stack.getMaxDamage());
        assertEquals("Wax sword wear witness", stack.getDisplayName());
        assertEquals("mining wear", damage, stack.getItemDamage());
    }
}
