package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Verify the actual probe's protocol or replay only its draw; no provider or world. */
public final class CensusPlanOfflineCheck {
    public static void main(String[] args) throws Exception {
        String protocolSha = args[1];
        JsonObject protocol = CensusPlan.validateProtocol(Files.readAllBytes(Paths.get(args[0])), protocolSha);
        if (args.length == 2) {
            System.out.println(protocol.get("world_seed").getAsLong());
            return;
        }
        JsonObject raw = read(args[2]);
        CensusPlan plan = new CensusPlan(raw.get("run_id").getAsString(), protocolSha, raw, protocol.getAsJsonObject("nests"));
        String written = CensusPlan.writeNew(CensusPlan.PLAN, plan.json);
        CensusPlan.verifyPlan(written);
    }

    private static JsonObject read(String file) throws Exception {
        return new JsonParser().parse(new String(Files.readAllBytes(Paths.get(file)), StandardCharsets.UTF_8)).getAsJsonObject();
    }
}
