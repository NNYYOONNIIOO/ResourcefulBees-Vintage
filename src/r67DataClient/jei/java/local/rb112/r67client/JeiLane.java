package local.rb112.r67client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.client.jei.centrifuge.CentrifugeCategory;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.proxy.ClientProxy;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.gui.IRecipeLayoutDrawable;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetworkManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Read-only JEI evidence for the two private centrifuge recipes in the R67 witness world. */
@Mod.EventBusSubscriber(modid = "rbr67dataclient", value = Side.CLIENT)
public final class JeiLane {
    private static final String UID = "resourcefulbees:centrifuge";
    private static final ResourceLocation VISIBLE = new ResourceLocation("r67centrifuge", "visible_nested");
    private static final ResourceLocation HIDDEN = new ResourceLocation("r67centrifuge", "hidden_partial");
    private static volatile IJeiRuntime runtime;

    // Client thread only. Keep login/reload observations even while the coordinator is on its server lanes.
    private static WorldClient world;
    private static NetworkManager connection;
    private static BeeTraitData view;
    private static IJeiRuntime sampledRuntime;
    private static long clientTick, firstViewTick, changedViewTick;
    private static int observedViews;
    private static boolean settled;

    private JeiLane() {}

    @JEIPlugin
    public static final class Observer implements IModPlugin {
        @Override public void onRuntimeAvailable(IJeiRuntime available) { runtime = available; }
    }

    @SubscribeEvent public static void observe(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !Boolean.getBoolean("rb.r67DataClient.enabled")) return;
        Minecraft mc = Minecraft.getMinecraft();
        clientTick++;
        NetworkManager channel = channel(mc);
        BeeTraitData current = publication(mc, channel);
        if (mc.world != world || channel != connection || current == null) {
            world = mc.world;
            connection = channel;
            view = null;
            observedViews = 0;
        }
        IJeiRuntime available = runtime;
        // Seeing the same view and runtime at two STARTs leaves a full END dispatch for WorldJeiRecipes.
        settled = current != null && current == view && available != null && available == sampledRuntime;
        if (current != null && current != view) {
            changedViewTick = clientTick;
            if (++observedViews == 1) firstViewTick = clientTick;
        }
        view = current;
        sampledRuntime = available;
    }

    public static JsonObject tick(Minecraft minecraft) throws Exception {
        if (!minecraft.isCallingFromMinecraftThread()) throw new IllegalStateException("JEI lane needs the client thread");
        IJeiRuntime available = runtime;
        NetworkManager channel = channel(minecraft);
        if (!settled || observedViews < 2 || available != sampledRuntime
                || minecraft.world != world || channel != connection || publication(minecraft, channel) != view) return null;

        Report report = new Report();
        report.data.addProperty("schema", "rb-r67-centrifuge-jei/v1");
        report.data.addProperty("runtime_class", available.getClass().getName());
        JsonObject publication = new JsonObject();
        publication.addProperty("same_world_and_connection", true);
        publication.addProperty("observed_client_views", observedViews);
        publication.addProperty("first_view_client_tick", firstViewTick);
        publication.addProperty("current_view_first_seen_client_tick", changedViewTick);
        publication.addProperty("sample_client_tick", clientTick);
        report.data.add("publication", publication);
        try {
            inspect(available.getRecipeRegistry(), report);
        } catch (RuntimeException | LinkageError e) {
            report.data.addProperty("registry_or_layout_error", e.toString());
            report.check("jei_observation_completed", false);
        }
        report.data.addProperty("status", report.passed ? "PASS" : "DIFFERENCE");
        return report.data;
    }

    private static NetworkManager channel(Minecraft mc) {
        NetHandlerPlayClient handler = mc.getConnection();
        return handler == null ? null : handler.getNetworkManager();
    }

    private static BeeTraitData publication(Minecraft mc, NetworkManager channel) {
        // In pinned R67 current(true) is null before login and has a fresh identity per accepted packet.
        return mc.world != null && mc.player != null && channel != null && channel.isChannelOpen()
                && !ClientProxy.awaitingWorldResourceView() ? BeeTraitRuntime.current(true) : null;
    }

    private static void inspect(IRecipeRegistry registry, Report report) {
        report.data.addProperty("registry_class", registry.getClass().getName());
        IRecipeCategory<?> registered = registry.getRecipeCategory(UID);
        JsonObject categoryEvidence = new JsonObject();
        categoryEvidence.addProperty("uid", UID);
        categoryEvidence.addProperty("registered_class", registered == null ? null : registered.getClass().getName());
        boolean listed = registered != null && registry.getRecipeCategories().contains(registered);
        categoryEvidence.addProperty("listed", listed);
        report.data.add("category", categoryEvidence);
        report.check("production_category_registered", registered instanceof CentrifugeCategory);
        report.check("category_listed", listed);
        if (!(registered instanceof CentrifugeCategory)) return;
        CentrifugeCategory category = (CentrifugeCategory) registered;

        List<? extends IRecipeWrapper> rows = registry.getRecipeWrappers(category);
        List<CentrifugeCategory.Recipe> visible = forId(rows, VISIBLE);
        int hidden = forId(rows, HIDDEN).size();
        JsonObject rowsEvidence = new JsonObject();
        rowsEvidence.addProperty(VISIBLE.toString(), visible.size());
        rowsEvidence.addProperty(HIDDEN.toString(), hidden);
        report.data.add("exact_id_matches_in_category", rowsEvidence);
        report.check("visible_row_once", visible.size() == 1);
        report.check("hidden_row_absent", hidden == 0);

        ItemStack charcoal = new ItemStack(Items.COAL, 1, 1);
        checkFocus(report, "charcoal_input", registry, category, IFocus.Mode.INPUT, charcoal, VISIBLE, true);
        checkFocus(report, "coal_input_excluded", registry, category, IFocus.Mode.INPUT, new ItemStack(Items.COAL), VISIBLE, false);
        checkFocus(report, "stick_input_excluded", registry, category, IFocus.Mode.INPUT, new ItemStack(Items.STICK), VISIBLE, false);
        checkFocus(report, "empty_jar_input_excluded", registry, category, IFocus.Mode.INPUT,
                new ItemStack(BeeContainers.jar()), HIDDEN, false);
        checkFocus(report, "paper_output_excluded", registry, category, IFocus.Mode.OUTPUT, new ItemStack(Items.PAPER, 2), HIDDEN, false);
        checkFocus(report, "lava_output_excluded", registry, category, IFocus.Mode.OUTPUT, new FluidStack(FluidRegistry.LAVA, 73), HIDDEN, false);
        IFocus<FluidStack> water = checkFocus(report, "water_output", registry, category, IFocus.Mode.OUTPUT,
                new FluidStack(FluidRegistry.WATER, 137), VISIBLE, true);
        if (visible.size() == 1) {
            // A fluid OUTPUT focus is required by this JEI API and cannot narrow the item INPUT group.
            IRecipeLayoutDrawable layout = registry.createRecipeLayoutDrawable(category, visible.get(0), water);
            inspectInput(layout, category, charcoal, report);
        }
    }

    private static <V> IFocus<V> checkFocus(Report report, String name, IRecipeRegistry registry, CentrifugeCategory category,
                                             IFocus.Mode mode, V value, ResourceLocation recipe, boolean expected) {
        IFocus<V> focus = registry.createFocus(mode, value);
        boolean listed = registry.getRecipeCategories(focus).contains(category);
        int matches = forId(registry.getRecipeWrappers(category, focus), recipe).size();
        JsonObject evidence = new JsonObject();
        evidence.addProperty("mode", mode.name());
        evidence.add("value", ingredient(value));
        evidence.addProperty("recipe_id", recipe.toString());
        evidence.addProperty("category_listed", listed);
        evidence.addProperty("exact_id_matches", matches);
        report.focus.add(name, evidence);
        report.check(name, expected ? listed && matches == 1 : matches == 0);
        return focus;
    }

    private static List<CentrifugeCategory.Recipe> forId(List<? extends IRecipeWrapper> rows, ResourceLocation id) {
        List<CentrifugeCategory.Recipe> matches = new ArrayList<>();
        for (IRecipeWrapper row : rows) {
            if (row instanceof CentrifugeCategory.Recipe && id.equals(((CentrifugeCategory.Recipe) row).id())) {
                matches.add((CentrifugeCategory.Recipe) row);
            }
        }
        return matches;
    }

    private static void inspectInput(IRecipeLayoutDrawable layout, CentrifugeCategory category, ItemStack charcoal, Report report) {
        JsonObject evidence = new JsonObject();
        evidence.addProperty("implementation", layout.getClass().getName());
        evidence.addProperty("category_uid", layout.getRecipeCategory().getUid());
        evidence.add("expected_input", ingredient(charcoal));
        JsonArray inputs = new JsonArray();
        boolean exact = false;
        for (Map.Entry<Integer, ? extends IGuiIngredient<ItemStack>> entry : layout.getItemStacks().getGuiIngredients().entrySet()) {
            IGuiIngredient<ItemStack> slot = entry.getValue();
            if (!slot.isInput()) continue;
            List<ItemStack> all = slot.getAllIngredients();
            ItemStack displayed = slot.getDisplayedIngredient();
            JsonObject input = new JsonObject();
            input.addProperty("slot", entry.getKey());
            input.add("displayed", ingredient(displayed));
            JsonArray alternatives = new JsonArray();
            all.forEach(stack -> alternatives.add(ingredient(stack)));
            input.add("alternatives", alternatives);
            inputs.add(input);
            exact |= entry.getKey() == 0 && all.size() == 1 && ItemStack.areItemStacksEqual(charcoal, all.get(0))
                    && displayed != null && ItemStack.areItemStacksEqual(charcoal, displayed);
        }
        boolean fluidInput = layout.getFluidStacks().getGuiIngredients().values().stream().anyMatch(slot -> slot.isInput());
        evidence.add("item_inputs", inputs);
        evidence.addProperty("has_fluid_input", fluidInput);
        report.data.add("visible_layout", evidence);
        report.check("layout_uses_registered_category", layout.getRecipeCategory() == category);
        report.check("layout_has_only_exact_charcoal_input", exact && inputs.size() == 1 && !fluidInput);
    }

    private static JsonElement ingredient(Object value) {
        JsonObject evidence = new JsonObject();
        if (value instanceof ItemStack && !((ItemStack) value).isEmpty()) {
            ItemStack stack = (ItemStack) value;
            evidence.addProperty("item", String.valueOf(stack.getItem().getRegistryName()));
            evidence.addProperty("meta", stack.getMetadata());
            evidence.addProperty("count", stack.getCount());
            evidence.addProperty("has_nbt", stack.hasTagCompound());
        } else if (value instanceof FluidStack) {
            FluidStack fluid = (FluidStack) value;
            evidence.addProperty("fluid", fluid.getFluid().getName());
            evidence.addProperty("amount_mb", fluid.amount);
        } else {
            return JsonNull.INSTANCE;
        }
        return evidence;
    }

    private static final class Report {
        final JsonObject data = new JsonObject();
        final JsonObject assertions = new JsonObject();
        final JsonObject focus = new JsonObject();
        boolean passed = true;

        Report() {
            data.add("assertions", assertions);
            data.add("focus", focus);
        }

        void check(String name, boolean passed) {
            assertions.addProperty(name, passed);
            this.passed &= passed;
        }
    }
}
