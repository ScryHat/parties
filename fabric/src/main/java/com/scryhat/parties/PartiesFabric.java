package com.scryhat.parties;

import net.fabricmc.api.ModInitializer;

public final class PartiesFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        Parties.initialize();
    }
}
