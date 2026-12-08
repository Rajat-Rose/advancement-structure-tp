package com.example.advancementtp;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public class StructureTeleporter {

    public static void teleportToRandomStructure(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        if (server == null) return;

        var registry = server.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        List<Holder.Reference<Structure>> allStructures = registry.listElements().toList();
        if (allStructures.isEmpty()) return;

        RandomSource random = player.getRandom();

        for (int attempt = 0; attempt < 10; attempt++) {
            Holder.Reference<Structure> chosen = allStructures.get(random.nextInt(allStructures.size()));
            ResourceKey<Level> targetDim = resolveDimension(chosen.value());
            ServerLevel targetLevel = server.getLevel(targetDim);
            if (targetLevel == null) continue;

            BlockPos searchOrigin = new BlockPos(
                    random.nextIntBetweenInclusive(-15000, 15000),
                    64,
                    random.nextIntBetweenInclusive(-15000, 15000)
            );

            var result = targetLevel.getChunkSource().getGenerator().findNearestMapStructure(
                    targetLevel,
                    HolderSet.direct(chosen),
                    searchOrigin,
                    100,
                    false
            );

            if (result != null) {
                BlockPos pos = result.getFirst();
                BlockPos safePos = findSafeY(targetLevel, pos.getX(), pos.getZ());
                Vec3 dest = new Vec3(safePos.getX() + 0.5, safePos.getY(), safePos.getZ() + 0.5);

                TeleportTransition transition = new TeleportTransition(
                        targetLevel,
                        dest,
                        Vec3.ZERO,
                        player.getYRot(),
                        player.getXRot(),
                        TeleportTransition.DO_NOTHING
                );
                player.teleport(transition);

                String structureName = chosen.unwrapKey()
                        .map(k -> k.identifier().getPath())
                        .orElse("unknown_structure");
                player.sendSystemMessage(Component.literal(
                        "§6Teleported to: §e" + structureName
                ));
                return;
            }
        }
    }

    private static ResourceKey<Level> resolveDimension(Structure structure) {
        var biomes = structure.biomes();
        if (biomes.stream().anyMatch(b -> b.is(BiomeTags.IS_NETHER))) {
            return Level.NETHER;
        }
        if (biomes.stream().anyMatch(b -> b.is(BiomeTags.IS_END))) {
            return Level.END;
        }
        return Level.OVERWORLD;
    }

    private static BlockPos findSafeY(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);

        if (level.dimension() == Level.NETHER) {
            for (int y = 115; y > 32; y--) {
                BlockPos feet = new BlockPos(x, y, z);
                if (level.getBlockState(feet.below()).isSolid()
                        && level.getBlockState(feet).isAir()
                        && level.getBlockState(feet.above()).isAir()) {
                    return feet;
                }
            }
            return new BlockPos(x, 70, z);
        }

        int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (topY <= level.getMinY()) {
            return new BlockPos(x, 80, z);
        }
        return new BlockPos(x, topY, z);
    }
}
