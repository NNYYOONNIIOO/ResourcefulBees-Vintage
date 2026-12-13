package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Resource;
import com.teamresourceful.resourcefulbees.logistics.CourierSnapshot.Location;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip.State;
import net.minecraft.client.resources.I18n;

import javax.annotation.Nullable;
import java.util.Locale;

/** Client labels only. Route types, courier state and snapshot values remain unchanged on the wire. */
final class ColonyGuiText {
    private static final String PREFIX = "gui.resourcefulbees.colony_controller.";

    private ColonyGuiText() {}

    static String label(String key, Object... args) { return I18n.format(PREFIX + key, args); }

    static String resource(Resource type) { return enumLabel("resource.", type); }

    // In en_us the detail value was title case, but the dropdown used the uppercase enum spelling.
    static String location(Location location, boolean badge) {
        return enumLabel(badge ? "location_badge." : "location.", location);
    }

    static String state(@Nullable State state) { return state == null ? label("unknown") : enumLabel("state.", state); }

    static String cargo(int amount, String name) {
        // Positive cargo names are snapshot data (possibly a custom item name); do not parse or translate them as keys.
        String value = amount < 0 ? label("unknown") : amount == 0 ? I18n.format("gui.resourcefulbees.fluids.empty")
                : label("courier.cargo_amount", amount, name);
        return label("courier.cargo", value);
    }

    private static String enumLabel(String group, Enum<?> value) {
        return label(group + value.name().toLowerCase(Locale.ROOT));
    }
}
