package dev.heitorrosa.nodebuffutils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;


public final class NodebuffUtilsConfig {

    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("nodebuff-utils.json");

    public static boolean oldEating = true;
    public static boolean itemUsePriority = true;
    public static boolean dropCarriedOnClose = true;
    public static boolean hideStatusEffects = true;
    public static boolean clickOnDown = true;
    public static final List<String> lockedNames = new ArrayList<>();

    private NodebuffUtilsConfig() {
    }

    public static void load() {
        try {
            if (Files.exists(PATH)) {
                JsonObject json = JsonParser.parseString(Files.readString(PATH)).getAsJsonObject();
                if (hasBoolean(json, "oldEating")) {
                    oldEating = json.get("oldEating").getAsBoolean();
                }
                if (hasBoolean(json, "itemUsePriority")) {
                    itemUsePriority = json.get("itemUsePriority").getAsBoolean();
                }
                if (hasBoolean(json, "dropCarriedOnClose")) {
                    dropCarriedOnClose = json.get("dropCarriedOnClose").getAsBoolean();
                }
                if (hasBoolean(json, "hideStatusEffects")) {
                    hideStatusEffects = json.get("hideStatusEffects").getAsBoolean();
                }
                if (hasBoolean(json, "clickOnDown")) {
                    clickOnDown = json.get("clickOnDown").getAsBoolean();
                }
                if (isJsonArray(json, "lockedNames")) {
                    lockedNames.clear();
                    for (JsonElement element : json.getAsJsonArray("lockedNames")) {
                        if (element != null && element.isJsonPrimitive()) {
                            String name = element.getAsString();
                            if (name != null) {
                                lockedNames.add(name);
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean hasBoolean(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key) != null && json.get(key).isJsonPrimitive();
    }

    private static boolean isJsonArray(JsonObject json, String key) {
        return json != null && json.has(key) && json.get(key) != null && json.get(key).isJsonArray();
    }

    public static void save() {
        JsonObject json = new JsonObject();
        json.addProperty("oldEating", oldEating);
        json.addProperty("itemUsePriority", itemUsePriority);
        json.addProperty("dropCarriedOnClose", dropCarriedOnClose);
        json.addProperty("hideStatusEffects", hideStatusEffects);
        json.addProperty("clickOnDown", clickOnDown);
        JsonArray names = new JsonArray();
        for (String name : lockedNames) {
            if (name != null) {
                names.add(name);
            }
        }
        json.add("lockedNames", names);
        try {
            Files.writeString(PATH, json.toString());
        } catch (IOException ignored) {
        }
    }
}
