package com.teamresourceful.resourcefulbees.hive;

import com.teamresourceful.resourcefulbees.hive.WaxHangingSignInteraction.Applicator;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.FFDSignText;
import xy177.farmersfuturedelight.common.network.PacketSignText;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import static org.junit.Assert.*;

public class WaxHangingSignTextTest {
    @BeforeClass public static void registerWax() { WaxTestRegistries.register(); }

    @Test public void frontBackAttachmentAndWaxSurviveTileAndUpdateTagRoundTrip() {
        for (String id : new String[] {"waxed_hanging_sign", "waxed_wall_hanging_sign"}) {
            BlockWaxedHangingSign block = (BlockWaxedHangingSign) WaxContent.block(id);
            BlockWaxedHangingSign.Tile sign = block.createNewTileEntity(null, 0);
            sign.setPos(new BlockPos(5, 64, -5));
            sign.setAttached(block instanceof BlockWaxedHangingSign.Ceiling);
            sign.signText[0] = new TextComponentString("Entrance");
            sign.signText[2] = new TextComponentString("North");
            FFDSignText.setBackText(sign, new ITextComponent[] {new TextComponentString("Exit"), new TextComponentString(""),
                    new TextComponentString("South"), new TextComponentString("")});
            FFDSignText.applyDye(sign, EnumDyeColor.RED, true);
            FFDSignText.setGlowing(sign, true, true);
            FFDSignText.setWaxed(sign, true);

            NBTTagCompound saved = sign.writeToNBT(new NBTTagCompound());
            assertEquals("resourcefulbees:waxed_hanging_sign", saved.getString("id"));
            SPacketUpdateTileEntity update = sign.getUpdatePacket();
            assertEquals(0, update.getTileEntityType()); // Route via onDataPacket, not vanilla sign type 9.
            assertEquals(saved, update.getNbtCompound());
            assertEquals(sign.getPos(), update.getPos());
            BlockWaxedHangingSign.Tile restored = (BlockWaxedHangingSign.Tile) TileEntity.create(null, saved);
            assertNotNull(restored);
            assertEquals(sign.isAttached(), restored.isAttached());
            assertFalse(restored.getIsEditable());
            assertTrue(FFDSignText.isWaxed(restored));
            assertEquals("Entrance", restored.signText[0].getUnformattedText());
            assertEquals("", restored.signText[1].getUnformattedText());
            assertEquals("North", restored.signText[2].getUnformattedText());
            assertEquals("Exit", FFDSignText.getBackText(restored)[0].getUnformattedText());
            assertEquals("South", FFDSignText.getBackText(restored)[2].getUnformattedText());
            assertFalse(FFDSignText.isGlowing(restored, false));
            assertTrue(FFDSignText.isGlowing(restored, true));
            assertEquals(FFDSignText.getTextColor(sign, true), FFDSignText.getTextColor(restored, true));
        }
    }

    @Test public void applicatorsOnlyChangeTheChosenNonemptySideExceptWaxLocksTheWholeSign() {
        BlockWaxedHangingSign.Tile sign = new BlockWaxedHangingSign.Tile();
        sign.signText[1] = new TextComponentString("Front");
        assertNull(WaxHangingSignInteraction.apply(sign, true, Applicator.DYE, EnumDyeColor.BLUE));
        FFDSignText.setBackText(sign, new ITextComponent[] {new TextComponentString("Back"), new TextComponentString(""), new TextComponentString(""), new TextComponentString("")});
        assertSame(FFDSounds.DYE_USE, WaxHangingSignInteraction.apply(sign, true, Applicator.DYE, EnumDyeColor.BLUE));
        assertEquals(0, FFDSignText.getTextColor(sign, false));
        assertEquals(255, FFDSignText.getTextColor(sign, true));
        assertSame(FFDSounds.GLOW_INK_SAC_USE, WaxHangingSignInteraction.apply(sign, true, Applicator.GLOW, null));
        assertNull(WaxHangingSignInteraction.apply(sign, true, Applicator.GLOW, null));
        assertTrue(FFDSignText.isGlowing(sign, true));
        assertFalse(FFDSignText.isGlowing(sign, false));
        assertSame(FFDSounds.INK_SAC_USE, WaxHangingSignInteraction.apply(sign, true, Applicator.INK, null));
        assertFalse(FFDSignText.isGlowing(sign, true));
        assertSame(FFDSounds.HONEYCOMB_WAX_ON, WaxHangingSignInteraction.apply(sign, false, Applicator.WAX, null));
        assertSame(FFDSounds.SIGN_WAXED_INTERACT_FAIL,
                WaxHangingSignInteraction.apply(sign, true, Applicator.DYE, EnumDyeColor.RED));
        assertEquals(255, FFDSignText.getTextColor(sign, true));
    }

    @Test public void usesThePublishedFfdFourLineTwoSidedPacketFormat() {
        BlockPos pos = new BlockPos(-2, 70, 24);
        String[] lines = {"Exit", "", "Beehives", "\u897f"};
        ByteBuf first = Unpooled.buffer();
        ByteBuf second = Unpooled.buffer();
        try {
            new PacketSignText(pos, true, lines).toBytes(first);
            PacketSignText decoded = new PacketSignText();
            decoded.fromBytes(first);
            decoded.toBytes(second);
            assertEquals(pos.toLong(), second.readLong());
            assertTrue(second.readBoolean());
            for (String line : lines) assertEquals(line, ByteBufUtils.readUTF8String(second));
            assertFalse(second.isReadable());
        } finally {
            first.release();
            second.release();
        }
    }
}
