/*
 * WorldEdit, a Minecraft world manipulation toolkit
 * Copyright (C) sk89q <http://www.sk89q.com>
 * Copyright (C) WorldEdit team and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.sk89q.worldedit.neoforge;

import com.sk89q.worldedit.util.PropertiesConfiguration;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class NeoForgeConfiguration extends PropertiesConfiguration {

    public boolean creativeEnable = false;
    public boolean cheatMode = false;
    //FAWE start
    /**
     * Run onRemove/onPlace, block entity creation, capability invalidation and neighbour updates for blocks of other
     * mods after FAWE's fast chunk writes (see NeoForgeBlockCallbacks).
     */
    public boolean modCallbacks = true;
    /**
     * Blocks ({@code modid:block}) or whole mods ({@code modid}) that always go through vanilla's {@code Level#setBlock}
     * after FAWE's fast write, for mods that hook {@code LevelChunk#setBlockState} directly. Read once at the first edit.
     */
    public Set<String> vanillaPath = Set.of();
    //FAWE end

    public NeoForgeConfiguration(NeoForgeWorldEdit mod) {
        super(mod.getWorkingDir().resolve("worldedit.properties"));
    }

    @Override
    protected void loadExtra() {
        creativeEnable = getBool("use-in-creative", false);
        cheatMode = getBool("cheat-mode", false);
        modCallbacks = getBool("fawe-mod-callbacks", true);
        vanillaPath = getStringSet("fawe-vanilla-path", new String[0]).stream()
                .map(s -> s.trim().toLowerCase(Locale.ROOT))
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Path getWorkingDirectoryPath() {
        return NeoForgeWorldEdit.inst.getWorkingDir();
    }
}
