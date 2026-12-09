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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import java.util.List;

public class StructureTeleporter {

    private static final int MAX_ATTEMPTS = 14;
    private static final int COORD_BOUND = 75_000; // Searches across -75,000 to +75,000
    private static final int SEARCH_RADIUS_CHUNKS = 96;
    private static final int SAFE_SCAN_RADIUS = 8;

    public static void teleportToRandomStructure(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        if (server == null) return;

        var registry = server.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        List<Holder.Reference<Structure>> allStructures = registry.listElements().toList();
        if (allStructures.isEmpty()) return;

        RandomSource random = player.getRandom();

        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            Holder.Reference<Structure> chosen = allStructures.get(random.nextInt(allStructures.size()));
            ResourceKey<Level> targetDim = resolveDimension(chosen.value());
            ServerLevel targetLevel = server.getLevel(targetDim);
            if (targetLevel == null) continue;

            // Pick a random point far across the world so results stay unpredictable, not "nearest" to player
            int dimBound = (targetDim == Level.NETHER) ? Math.min(COORD_BOUND, 30_000) : COORD_BOUND;
            BlockPos searchOrigin = new BlockPos(
                    random.nextIntBetweenInclusive(-dimBound, dimBound),
                    64,
                    random.nextIntBetweenInclusive(-dimBound, dimBound)
            );

            var result = targetLevel.getChunkSource().getGenerator().findNearestMapStructure(
                    targetLevel,
                    HolderSet.direct(chosen),
                    searchOrigin,
                    SEARCH_RADIUS_CHUNKS,
                    false
            );

            if (result != null) {
                BlockPos structurePos = result.getFirst();
                BlockPos safePos = findSafeSpot(targetLevel, structurePos.getX(), structurePos.getZ());
                if (safePos == null) continue;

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

    private static BlockPos findSafeSpot(ServerLevel level, int centerX, int centerZ) {
        for (int radius = 0; radius <= SAFE_SCAN_RADIUS; radius++) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;

                    int x = centerX + dx;
                    int z = centerZ + dz;
                    level.getChunk(x >> 4, z >> 4);

                    BlockPos candidate = findSafeColumn(level, x, z);
                    if (candidate != null) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private static BlockPos findSafeColumn(ServerLevel level, int x, int z) {
        if (level.dimension() == Level.NETHER) {
            for (int y = 115; y >= 33; y--) {
                BlockPos feet = new BlockPos(x, y, z);
                if (isSafeStandPos(level, feet)) {
                    return feet;
                }
            }
            return null;
        }

        if (level.dimension() == Level.END) {
            int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
            if (topY <= level.getMinY() + 5) {
                return null;
            }
            for (int y = topY; y >= level.getMinY() + 5; y--) {
                BlockPos feet = new BlockPos(x, y, z);
                if (isSafeStandPos(level, feet)) {
                    return feet;
                }
            }
            return null;
        }

        int topY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        if (topY <= level.getMinY()) {
            return null;
        }

        for (int offset = 0; offset <= 5; offset++) {
            BlockPos feet = new BlockPos(x, topY - offset, z);
            if (isSafeStandPos(level, feet)) {
                return feet;
            }
        }
        return null;
    }

    private static boolean isSafeStandPos(ServerLevel level, BlockPos feet) {
        if (feet.getY() <= level.getMinY() + 2) {
            return false;
        }

        BlockState floor = level.getBlockState(feet.below());
        BlockState body = level.getBlockState(feet);
        BlockState head = level.getBlockState(feet.above());

        if (!floor.isSolid() || !floor.getFluidState().isEmpty() || isHazardousFloor(floor)) {
            return false;
        }
        if (!isPassableSafeSpace(body) || !isPassableSafeSpace(head)) {
            return false;
        }
        if (hasFallingBlockAbove(level, feet)) {
            return false;
        }
        return true;
    }

    private static boolean isPassableSafeSpace(BlockState state) {
        if (!state.getFluidState().isEmpty()) {
            return false;
        }
        if (state.isAir()) {
            return true;
        }
        return !state.isSolid() && !isHazardousBlock(state);
    }

    private static boolean isHazardousFloor(BlockState state) {
        return isHazardousBlock(state)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CAMPFIRE)
                || state.is(Blocks.SOUL_CAMPFIRE)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.SWEET_BERRY_BUSH);
    }

    private static boolean isHazardousBlock(BlockState state) {
        return state.is(Blocks.LAVA)
                || state.is(Blocks.FIRE)
                || state.is(Blocks.SOUL_FIRE);
    }

    private static boolean hasFallingBlockAbove(ServerLevel level, BlockPos feet) {
        for (int dy = 2; dy <= 5; dy++) {
            BlockState above = level.getBlockState(feet.above(dy));
            if (above.is(Blocks.SAND)
                    || above.is(Blocks.RED_SAND)
                    || above.is(Blocks.GRAVEL)
                    || above.is(Blocks.SUSPICIOUS_SAND)
                    || above.is(Blocks.SUSPICIOUS_GRAVEL)
                    || above.is(Blocks.ANVIL)
                    || above.is(Blocks.CHIPPED_ANVIL)
                    || above.is(Blocks.DAMAGED_ANVIL)
                    || above.is(Blocks.DRAGON_EGG)) {
                return true;
            }
        }
        return false;
    }
}
