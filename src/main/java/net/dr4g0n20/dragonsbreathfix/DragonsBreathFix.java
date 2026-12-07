package net.dr4g0n20.dragonsbreathfix;

import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DragonsBreathFix extends JavaPlugin implements Listener {

    // Minecraft 1.12.2 object type 3 is Area Effect Cloud.
    private static final int AREA_EFFECT_CLOUD_TYPE_ID = 3;
    private static final String HANDLER_NAME = "dragonsbreathfix_cloud_filter";

    private final Map<UUID, Channel> playerChannels = new ConcurrentHashMap<UUID, Channel>();
    private final AtomicBoolean packetWarningLogged = new AtomicBoolean(false);

    private boolean hideCloudEntities;
    private boolean particlesEnabled;
    private boolean useCloudColour;
    private int particleInterval;
    private int particlesPerCloud;
    private double particleHeight;
    private BukkitTask particleTask;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        Bukkit.getPluginManager().registerEvents(this, this);

        if (hideCloudEntities) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                injectFilter(player);
            }
        }

        if (particlesEnabled) {
            startParticleTask();
        }

        getLogger().info("Enabled without ProtocolLib. Server-side area effects remain active.");
    }

    private void loadSettings() {
        hideCloudEntities = getConfig().getBoolean("hide-cloud-entities", true);
        particlesEnabled = getConfig().getBoolean("particles.enabled", true);
        useCloudColour = getConfig().getBoolean("particles.use-cloud-colour", true);
        particleInterval = Math.max(1, getConfig().getInt("particles.interval-ticks", 4));
        particlesPerCloud = Math.max(0, getConfig().getInt("particles.count-per-cloud", 6));
        particleHeight = getConfig().getDouble("particles.height-offset", 0.15D);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (hideCloudEntities) {
            // Let Spigot finish creating the player's network connection first.
            Bukkit.getScheduler().runTask(this, new Runnable() {
                @Override
                public void run() {
                    injectFilter(event.getPlayer());
                }
            });
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        removeFilter(event.getPlayer().getUniqueId());
    }

    private void injectFilter(Player player) {
        try {
            Channel channel = findPlayerChannel(player);
            if (channel == null) {
                getLogger().warning("Could not find the network channel for " + player.getName()
                        + "; their cloud packets will not be filtered.");
                return;
            }

            playerChannels.put(player.getUniqueId(), channel);
            channel.eventLoop().execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (!channel.isActive()) {
                            return;
                        }
                        if (channel.pipeline().get(HANDLER_NAME) != null) {
                            channel.pipeline().remove(HANDLER_NAME);
                        }
                        if (channel.pipeline().get("packet_handler") == null) {
                            getLogger().warning("Could not install cloud filter for " + player.getName()
                                    + ": packet_handler was not found.");
                            return;
                        }
                        channel.pipeline().addBefore("packet_handler", HANDLER_NAME,
                                new CloudSpawnFilter());
                    } catch (RuntimeException exception) {
                        getLogger().warning("Could not install cloud filter for " + player.getName()
                                + ": " + exception.getMessage());
                    }
                }
            });
        } catch (Exception exception) {
            getLogger().warning("Could not access the network channel for " + player.getName()
                    + ": " + exception.getMessage());
        }
    }

    private Channel findPlayerChannel(Player player) throws Exception {
        Method getHandle = player.getClass().getMethod("getHandle");
        Object entityPlayer = getHandle.invoke(player);
        Object playerConnection = findObjectByClassName(entityPlayer, "PlayerConnection");
        if (playerConnection == null) {
            throw new IllegalStateException("PlayerConnection was not found");
        }
        Object networkManager = findObjectByClassName(playerConnection, "NetworkManager");
        if (networkManager == null) {
            throw new IllegalStateException("NetworkManager was not found");
        }

        Class<?> current = networkManager.getClass();
        while (current != null) {
            for (Field field : current.getDeclaredFields()) {
                if (Channel.class.isAssignableFrom(field.getType())) {
                    field.setAccessible(true);
                    Object value = field.get(networkManager);
                    if (value instanceof Channel) {
                        return (Channel) value;
                    }
                }
            }
            current = current.getSuperclass();
        }
        throw new IllegalStateException("Netty Channel field was not found");
    }

    private Object findObjectByClassName(Object instance, String simpleName) throws Exception {
        Class<?> current = instance.getClass();
        while (current != null) {
            for (Field field : current.getDeclaredFields()) {
                if (field.getType().getSimpleName().equals(simpleName)) {
                    field.setAccessible(true);
                    return field.get(instance);
                }
            }
            current = current.getSuperclass();
        }
        return null;
    }

    private void removeFilter(UUID playerId) {
        Channel channel = playerChannels.remove(playerId);
        if (channel == null) {
            return;
        }
        channel.eventLoop().execute(new Runnable() {
            @Override
            public void run() {
                if (channel.pipeline().get(HANDLER_NAME) != null) {
                    channel.pipeline().remove(HANDLER_NAME);
                }
            }
        });
    }

    private final class CloudSpawnFilter extends ChannelDuplexHandler {
        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
                throws Exception {
            if (message != null
                    && message.getClass().getName().endsWith("PacketPlayOutSpawnEntity")) {
                try {
                    // In the Spigot 1.12.2 NMS packet, field 'f' is the object type ID.
                    Field typeField = message.getClass().getDeclaredField("f");
                    typeField.setAccessible(true);
                    if (typeField.getInt(message) == AREA_EFFECT_CLOUD_TYPE_ID) {
                        promise.setSuccess();
                        return;
                    }
                } catch (Exception exception) {
                    if (packetWarningLogged.compareAndSet(false, true)) {
                        getLogger().warning("Could not inspect a 1.12.2 spawn-object packet; "
                                + "that packet will be sent normally. " + exception.getMessage());
                    }
                }
            }
            super.write(context, message, promise);
        }
    }

    private void startParticleTask() {
        particleTask = Bukkit.getScheduler().runTaskTimer(this, new Runnable() {
            @Override
            public void run() {
                for (World world : Bukkit.getWorlds()) {
                    for (AreaEffectCloud cloud : world.getEntitiesByClass(AreaEffectCloud.class)) {
                        if (!cloud.isValid() || cloud.isDead()) {
                            continue;
                        }
                        displaySplashStyleParticles(cloud);
                    }
                }
            }
        }, particleInterval, particleInterval);
    }

    private void displaySplashStyleParticles(AreaEffectCloud cloud) {
        if (particlesPerCloud <= 0) {
            return;
        }

        Location centre = cloud.getLocation();
        World world = cloud.getWorld();
        double radius = Math.max(0.25D, cloud.getRadius());
        Color colour = useCloudColour ? cloud.getColor() : Color.WHITE;

        double red = colour.getRed() / 255.0D;
        double green = colour.getGreen() / 255.0D;
        double blue = colour.getBlue() / 255.0D;

        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < particlesPerCloud; i++) {
            double angle = random.nextDouble(0.0D, Math.PI * 2.0D);
            double distance = Math.sqrt(random.nextDouble()) * radius;
            double x = centre.getX() + Math.cos(angle) * distance;
            double z = centre.getZ() + Math.sin(angle) * distance;
            double y = centre.getY() + particleHeight;
            world.spawnParticle(Particle.SPELL_MOB, x, y, z, 0,
                    red, green, blue, 1.0D);
        }
    }

    @Override
    public void onDisable() {
        if (particleTask != null) {
            particleTask.cancel();
            particleTask = null;
        }
        for (UUID playerId : playerChannels.keySet()) {
            removeFilter(playerId);
        }
        playerChannels.clear();
    }
}
