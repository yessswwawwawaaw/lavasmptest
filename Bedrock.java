package me.lava;

import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.UUID;
import java.util.function.Consumer;

/** Only touched when Floodgate is installed. */
final class Bedrock {
    static boolean is(UUID id) { return FloodgateApi.getInstance().isFloodgatePlayer(id); }

    static void ask(UUID id, String title, String text, Consumer<Boolean> done) {
        FloodgateApi.getInstance().sendForm(id, ModalForm.builder()
                .title(title).content(text).button1("Accept").button2("Deny")
                .validResultHandler(response -> done.accept(response.clickedFirst())));
    }
}
