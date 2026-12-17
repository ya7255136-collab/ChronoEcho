package com.feiyu.chronoecho.events;

import com.feiyu.chronoecho.ChronoEchoMod;
import com.feiyu.chronoecho.capture.BlockActorContext;
import com.feiyu.chronoecho.command.ChronoCommands;
import com.feiyu.chronoecho.server.ServerState;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = ChronoEchoMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ChronoForgeEvents {
    private ChronoForgeEvents() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        ServerState.create(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ServerState st = ServerState.getIfPresent(event.getServer());
        if (st != null) {
            com.feiyu.chronoecho.server.VideoActions.pauseAll(st);
        }
        ServerState.shutdown(event.getServer());
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        ServerState state = ServerState.getIfPresent(event.getServer());
        if (state != null) {
            state.tick();
        }
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        ChronoCommands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onBlockBreak(BlockEvent.BreakEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            BlockActorContext.set(level, event.getPos(), event.getPlayer().getUUID());
        }
    }

    @SubscribeEvent
    public static void onBlockPlace(BlockEvent.EntityPlaceEvent event) {
        Entity entity = event.getEntity();
        if (event.getLevel() instanceof ServerLevel level && entity != null) {
            BlockActorContext.set(level, event.getPos(), entity.getUUID());
        }
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                Entity entity = event.getEntity();
                if (entity instanceof ItemEntity item) {
                    state.itemRecorder().onItemJoin(level, item);
                } else if (entity instanceof LightningBolt bolt) {
                    state.environmentRecorder().onLightning(level, bolt);
                } else {
                    state.entityRecorder().onEntityJoin(level, entity);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                if (event.getEntity() instanceof ItemEntity item) {
                    state.itemRecorder().onItemLeave(level, item);
                } else {
                    state.entityRecorder().onEntityLeave(level, event.getEntity());
                }
                com.feiyu.chronoecho.api.ChronoEchoApi.forgetEntity(event.getEntity().getUUID());
            }
        }
    }

    @SubscribeEvent
    public static void onItemPickup(EntityItemPickupEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.itemRecorder().onPickup(level, player, event.getItem());
            }
        }
    }

    @SubscribeEvent
    public static void onContainerOpen(PlayerContainerEvent.Open event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.containerRecorder().recordMenu(level, player, event.getContainer(), true);
            }
        }
    }

    @SubscribeEvent
    public static void onContainerClose(PlayerContainerEvent.Close event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ServerLevel level = player.serverLevel();
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.containerRecorder().recordMenu(level, player, event.getContainer(), false);
            }
        }
    }

    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        if (event.getLevel() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                Entity source = event.getExplosion().getDamageSource().getEntity();
                state.environmentRecorder().onExplosion(level, event.getAffectedBlocks(), source);
            }
        }
    }

    @SubscribeEvent
    public static void onLivingDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.entityRecorder().onDeath(level, entity);
            }
        }
    }

    @SubscribeEvent
    public static void onLivingHurt(LivingHurtEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                Entity source = event.getSource().getEntity();
                state.entityRecorder().onHurt(level, entity, event.getAmount(), source);
            }
        }
    }

    @SubscribeEvent
    public static void onLivingAttack(LivingAttackEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                Entity source = event.getSource().getEntity();
                state.entityRecorder().onAttack(level, entity, source);
            }
        }
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (event.getLevel() instanceof ServerLevel level && event.getEntity() instanceof ServerPlayer player) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.entityRecorder().onUseItem(level, player, event.getItemStack());
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        Player player = event.getEntity();
        if (player instanceof ServerPlayer serverPlayer
                && player.level() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.projections().onPlayerLoggedIn(serverPlayer);
                com.feiyu.chronoecho.server.VideoActions.syncOnLogin(serverPlayer, state);
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        Player player = event.getEntity();
        if (player instanceof ServerPlayer serverPlayer
                && player.level() instanceof ServerLevel level) {
            ServerState state = ServerState.getIfPresent(level.getServer());
            if (state != null) {
                state.projections().onPlayerLoggedOut(serverPlayer);
                state.entitySampler().onPlayerLoggedOut(serverPlayer);
                com.feiyu.chronoecho.server.VideoActions.onPlayerLoggedOut(serverPlayer, state);
            }
        }
    }
}
