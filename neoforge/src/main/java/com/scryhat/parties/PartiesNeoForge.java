package com.scryhat.parties;

import com.groupexp.GroupExperienceNeoForge;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;

@Mod(Parties.MOD_ID)
public final class PartiesNeoForge {
    public PartiesNeoForge(IEventBus bus) {
        new GroupExperienceNeoForge(bus);
    }
}
