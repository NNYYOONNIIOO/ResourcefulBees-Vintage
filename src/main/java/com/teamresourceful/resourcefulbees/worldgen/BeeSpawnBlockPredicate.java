package com.teamresourceful.resourcefulbees.worldgen;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients.SpawnBlockIdentity;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.BlockQuartz;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** LocationPredicate.block from the pinned 26.3 codec, evaluated against the legacy spawn cell. */
final class BeeSpawnBlockPredicate {
    private static final String FIELD = "spawnPredicate.block";
    private static final Pattern INTEGER = Pattern.compile("([-+]?(?:0|[1-9][0-9]*))([bBsSlL]?)");
    private static final Pattern DECIMAL = Pattern.compile("[-+]?(?:[0-9]+\\.?|[0-9]*\\.[0-9]+)(?:[eE][-+]?[0-9]+)?[dDfF]");
    private static final Pattern EXPONENT = Pattern.compile("[-+]?[0-9]+[eE][-+]?[0-9]+");
    private static final Pattern NUMERIC_PREFIX = Pattern.compile("[-+]?(?:[0-9]|\\.[0-9]).*");
    private static final Pattern DOUBLE = Pattern.compile("[-+]?(?:[0-9]+\\.|[0-9]*\\.[0-9]+)(?:[eE][-+]?[0-9]+)?");

    private BeeSpawnBlockPredicate() {}

    static BiPredicate<World, BlockPos> parse(@Nullable JsonElement value, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        // In JsonOps an explicit null optional field is the same as an absent field.
        if (absent(value)) return (world, pos) -> true;
        JsonObject json = BeeSpawnRules.object(value, FIELD);
        // These are the two flattened DataComponentMatchers codec fields, not speculative
        // aliases. Empty maps add no constraint. Nonempty ones have no lossless 1.12 analogue.
        for (String field : new String[]{"components", "predicates"}) {
            JsonElement raw = json.get(field);
            if (!absent(raw) && BeeSpawnRules.object(raw, FIELD + "." + field).size() != 0) {
                throw new BeeSpawnRules.Unsupported(FIELD + "." + field + " has no legacy component projection");
            }
        }
        // Like the donor record codec, ignore other, unknown object fields.
        List<SpawnBlockIdentity> blocks = identities(json.get("blocks"), tags);
        BeeSpawnStatePredicate state = BeeSpawnStatePredicate.parse(json.get("state"), FIELD + ".state");
        NBTTagCompound nbt = parseNbt(json.get("nbt"));
        return (world, pos) -> {
            // Even an empty BlockPredicate checks isLoaded in 26.3. Never query an absent chunk.
            if (!world.isValid(pos) || !world.isBlockLoaded(pos)) return false;
            if (blocks != null && blocks.isEmpty()) return false;
            IBlockState actual = world.getBlockState(pos);
            if (!matchesIdentity(blocks, world, pos, actual) || !matchesState(state, actual)) return false;
            if (nbt == null) return true;
            TileEntity tile = world.getTileEntity(pos);
            return tile != null && compareNbt(nbt, tile.writeToNBT(new NBTTagCompound()));
        };
    }

    @Nullable
    private static List<SpawnBlockIdentity> identities(@Nullable JsonElement raw, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        if (absent(raw)) return null;
        String field = FIELD + ".blocks";
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        if (raw.isJsonArray()) {
            for (JsonElement member : raw.getAsJsonArray()) ids.add(BeeSpawnRules.location(member, field));
        } else if (raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString()) {
            String text = raw.getAsString();
            if (text.startsWith("#")) {
                ResourceLocation tag = BeeSpawnRules.location(new JsonPrimitive(text.substring(1)), field);
                Set<ResourceLocation> members = tags.get(tag);
                if (members == null) throw new BeeSpawnRules.Unsupported("unmapped block tag #" + tag + " at " + field);
                ids.addAll(members);
            } else ids.add(BeeSpawnRules.location(raw, field));
        } else throw new IllegalArgumentException(field + " must be an ID, #tag or ID list");

        List<SpawnBlockIdentity> identities = new ArrayList<>();
        for (ResourceLocation id : ids) {
            SpawnBlockIdentity identity = LegacyBeeIngredients.spawnBlockIdentity(id);
            if (identity != null) identities.add(identity);
        }
        // A present but empty/unmapped holder set is false, never the omitted-field wildcard.
        // Capture the actual identities now, not a mutable tag map or a per-spawn registry lookup.
        return Collections.unmodifiableList(identities);
    }

    private static boolean matchesIdentity(@Nullable List<SpawnBlockIdentity> blocks, World world, BlockPos pos, IBlockState state) {
        if (blocks == null) return true;
        for (SpawnBlockIdentity block : blocks) if (block.matches(world, pos, state)) return true;
        return false;
    }

    private static boolean matchesState(BeeSpawnStatePredicate properties, IBlockState actual) {
        if (actual.getBlock() == Blocks.QUARTZ_BLOCK) {
            EnumFacing.Axis axis;
            switch (actual.getValue(BlockQuartz.VARIANT)) {
                case LINES_X: axis = EnumFacing.Axis.X; break;
                case LINES_Y: axis = EnumFacing.Axis.Y; break;
                case LINES_Z: axis = EnumFacing.Axis.Z; break;
                default: axis = null;
            }
            // Plain/chiseled quartz have no properties; the old variant is not a modern property.
            return properties.matches(name -> "axis".equals(name) ? axis : null,
                    (name, value) -> EnumFacing.Axis.byName(value));
        }
        if (actual.getBlock() == Blocks.FURNACE || actual.getBlock() == Blocks.LIT_FURNACE) {
            return properties.matches(name -> {
                if ("lit".equals(name)) return actual.getBlock() == Blocks.LIT_FURNACE;
                return "facing".equals(name) ? actual.getValue(BlockFurnace.FACING) : null;
            }, (name, value) -> "lit".equals(name) ? parseBoolean(value) : BlockFurnace.FACING.parseValue(value).orNull());
        }
        return properties.matches(actual);
    }

    @Nullable
    private static Boolean parseBoolean(String value) {
        if ("true".equals(value)) return Boolean.TRUE;
        if ("false".equals(value)) return Boolean.FALSE;
        return null;
    }
    private static boolean absent(@Nullable JsonElement value) { return value == null || value.isJsonNull(); }

    @Nullable
    private static NBTTagCompound parseNbt(@Nullable JsonElement raw) {
        if (absent(raw)) return null;
        if (raw.isJsonObject()) return (NBTTagCompound) jsonNbt(raw);
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(FIELD + ".nbt must be a compound or SNBT string");
        }
        try {
            return JsonToNBT.getTagFromJson(legacySnbt(raw.getAsString()));
        } catch (NBTException invalid) {
            // The modern ListTag can contain mixed types; the old binary list cannot.
            if (invalid.getMessage().contains("Unable to insert")) throw unsupportedNbt("incompatible list or array types");
            throw new IllegalArgumentException(FIELD + ".nbt: " + invalid.getMessage(), invalid);
        }
    }

    /** Match the fixed DFU JsonOps -> NbtOps conversion; JSON numbers are not parsed as SNBT. */
    private static NBTBase jsonNbt(JsonElement value) {
        if (value.isJsonObject()) {
            NBTTagCompound compound = new NBTTagCompound();
            for (Map.Entry<String, JsonElement> pair : value.getAsJsonObject().entrySet()) {
                compound.setTag(pair.getKey(), jsonNbt(pair.getValue()));
            }
            return compound;
        }
        if (value.isJsonArray()) {
            NBTTagList list = new NBTTagList();
            for (JsonElement member : value.getAsJsonArray()) {
                NBTBase tag = jsonNbt(member);
                if (list.tagCount() != 0 && list.getTagType() != tag.getId()) throw unsupportedNbt("heterogeneous list");
                list.appendTag(tag);
            }
            return list;
        }
        if (!value.isJsonPrimitive()) throw unsupportedNbt("null compound/list element");
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (primitive.isString()) return new NBTTagString(primitive.getAsString());
        if (primitive.isBoolean()) return new NBTTagByte(primitive.getAsBoolean() ? (byte) 1 : (byte) 0);
        BigDecimal number = primitive.getAsBigDecimal();
        try {
            long integral = number.longValueExact();
            if (integral == (byte) integral) return new NBTTagByte((byte) integral);
            if (integral == (short) integral) return new NBTTagShort((short) integral);
            if (integral == (int) integral) return new NBTTagInt((int) integral);
            return new NBTTagLong(integral);
        } catch (ArithmeticException fractionOrLargeInteger) {
            double decimal = number.doubleValue();
            if (!Double.isFinite(decimal)) throw unsupportedNbt("non-finite number");
            return (float) decimal == decimal ? new NBTTagFloat((float) decimal) : new NBTTagDouble(decimal);
        }
    }

    /**
     * 1.12 SNBT handles the common compound/list/typed-array syntax. Translate single quotes
     * and conservatively reject newer literals/escapes instead of letting the old numeric
     * parser silently reinterpret a valid modern number as an unquoted NBT string.
     */
    private static String legacySnbt(String text) {
        StringBuilder old = new StringBuilder(text.length());
        for (int i = 0; i < text.length();) {
            char next = text.charAt(i++);
            if (next == '\'' || next == '"') {
                old.append('"');
                char quote = next;
                boolean closed = false;
                while (i < text.length()) {
                    next = text.charAt(i++);
                    if (next == quote) { old.append('"'); closed = true; break; }
                    if (next == '\\') {
                        if (i == text.length()) break;
                        next = text.charAt(i++);
                        if (next != quote && next != '\\') throw unsupportedNbt("newer SNBT escape");
                    }
                    if (next == '"' || next == '\\') old.append('\\');
                    old.append(next);
                }
                if (!closed) throw new IllegalArgumentException(FIELD + ".nbt has an unterminated SNBT string");
            } else if (unquoted(next)) {
                int start = i - 1;
                while (i < text.length() && unquoted(text.charAt(i))) i++;
                String token = text.substring(start, i);
                int lookahead = i;
                while (lookahead < text.length() && Character.isWhitespace(text.charAt(lookahead))) lookahead++;
                if ((lookahead == text.length() || text.charAt(lookahead) != ':') && NUMERIC_PREFIX.matcher(token).matches()) {
                    // 1.12 accepts scientific notation without a dot only with a double suffix.
                    if (EXPONENT.matcher(token).matches()) token += "d";
                    checkNumericToken(token);
                }
                old.append(token);
            } else {
                if (next == '(' || next == ')') throw unsupportedNbt("newer SNBT expression");
                old.append(next);
            }
        }
        return old.toString();
    }

    private static boolean unquoted(char c) {
        return c >= '0' && c <= '9' || c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z'
                || c == '_' || c == '-' || c == '+' || c == '.';
    }

    private static void checkNumericToken(String token) {
        Matcher integer = INTEGER.matcher(token);
        try {
            if (integer.matches()) {
                String number = integer.group(1);
                switch (integer.group(2).toLowerCase(Locale.ROOT)) {
                    case "b": Byte.parseByte(number); break;
                    case "s": Short.parseShort(number); break;
                    case "l": Long.parseLong(number); break;
                    default: Integer.parseInt(number); break;
                }
                return;
            }
            if (DECIMAL.matcher(token).matches()) {
                char suffix = token.charAt(token.length() - 1);
                if (suffix == 'f' || suffix == 'F' ? Float.isFinite(Float.parseFloat(token)) : Double.isFinite(Double.parseDouble(token))) return;
            } else if (DOUBLE.matcher(token).matches() && Double.isFinite(Double.parseDouble(token))) return;
        } catch (NumberFormatException overflow) {
            // JsonToNBT would otherwise fall back to NBTTagString for an out-of-range literal.
        }
        throw unsupportedNbt("unrepresentable SNBT numeric literal " + token);
    }

    private static BeeSpawnRules.Unsupported unsupportedNbt(String detail) {
        return new BeeSpawnRules.Unsupported(FIELD + ".nbt: " + detail);
    }

    /** NbtUtils.compareNbt(..., true), including the donor's list minimum-size check missing in 1.12. */
    private static boolean compareNbt(NBTBase expected, @Nullable NBTBase actual) {
        if (actual == null || expected.getClass() != actual.getClass()) return false;
        if (expected instanceof NBTTagCompound) {
            NBTTagCompound want = (NBTTagCompound) expected, have = (NBTTagCompound) actual;
            for (String key : want.getKeySet()) if (!compareNbt(want.getTag(key), have.getTag(key))) return false;
            return true;
        }
        if (expected instanceof NBTTagList) {
            NBTTagList want = (NBTTagList) expected, have = (NBTTagList) actual;
            if (want.hasNoTags()) return have.hasNoTags();
            if (have.tagCount() < want.tagCount()) return false;
            for (int i = 0; i < want.tagCount(); i++) {
                boolean found = false;
                for (int j = 0; j < have.tagCount(); j++) if (compareNbt(want.get(i), have.get(j))) { found = true; break; }
                if (!found) return false;
            }
            return true;
        }
        return expected.equals(actual);
    }
}
