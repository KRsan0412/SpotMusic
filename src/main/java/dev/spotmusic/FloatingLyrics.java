package dev.spotmusic;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class FloatingLyrics {
    private static final Component EMPTY = Component.empty();

    private final Plugin plugin;
    private final Slot title = new Slot();
    private final Slot current = new Slot();
    private final Slot next = new Slot();
    private final Slot trail = new Slot();
    private BossBar bossBar;
    private String bossBarLabel;

    FloatingLyrics(Plugin plugin) {
        this.plugin = plugin;
    }

    void render(Player player, PlayerPreferences preferences, Playback playback, long now, boolean timed,
                Map<String, AiLyrics.Caption> captions) {
        String label = playback.track.label();
        updateBossBar(player, preferences.showBossBar, label, LyricColor.BarColor.resolve(preferences.color(LyricColor.BOSS_BAR)));
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) {
            clear();
            return;
        }
        Location base = player.getLocation();
        boolean hasLyrics = timed && !playback.track.lines().isEmpty();
        boolean showTitle = preferences.shareTitle && !player.isInvisible();
        boolean shareLyrics = preferences.shareLyrics && hasLyrics && !player.isInvisible();
        Set<Player> nearby = new HashSet<>();
        if (showTitle || shareLyrics) {
            for (Player viewer : player.getTrackedBy()) {
                if (viewer.canSee(player)) nearby.add(viewer);
            }
        }
        if (showTitle) {
            Set<Player> titleAudience = new HashSet<>(nearby);
            titleAudience.add(player);
            Location aboveHead = base.clone().add(0, player.getHeight() + 0.63, 0);
            title.update(aboveHead, Component.text(label, NamedTextColor.LIGHT_PURPLE), 0.83f, 0.42f, 255, false, titleAudience);
        } else {
            title.remove();
        }

        Set<Player> lyricAudience = shareLyrics ? nearby : new HashSet<>();
        if (preferences.showLyrics) lyricAudience.add(player);
        if (!hasLyrics || lyricAudience.isEmpty()) {
            current.remove();
            next.remove();
            trail.remove();
            return;
        }

        long position = playback.position(now) + preferences.globalOffset + preferences.trackOffset(playback.track.key());
        int upcoming = playback.track.firstAfter(position);
        LyricsTrack.Line active = null;
        int activeIndex = -1;
        for (int index = upcoming - 1; index >= 0; index--) {
            LyricsTrack.Line candidate = playback.track.lines().get(index);
            if (candidate.end() > position) {
                active = candidate;
                activeIndex = index;
                break;
            }
        }
        Component activeText = active == null || LyricsTrack.isInstrumental(active.text()) ? Component.text("...", NamedTextColor.GRAY)
            : withCaption(highlight(active, position, preferences), captions.get(active.text()), preferences);
        if (playback.track.provider() == LyricProvider.LRC_RED) {
            activeText = activeText.append(Component.newline()).append(Component.text("lrc.red", NamedTextColor.DARK_GRAY));
        }
        Component previewText = EMPTY;
        if (upcoming < playback.track.lines().size()) {
            LyricsTrack.Line preview = playback.track.lines().get(upcoming);
            if (preview.start() - position <= 3_500 && !LyricsTrack.isInstrumental(preview.text())) {
                previewText = Component.text(preview.text(), preferences.color(LyricColor.MAIN, NamedTextColor.GRAY));
            }
        }

        boolean around = preferences.placement == PlayerPreferences.Placement.AROUND;
        double angle = Math.toRadians(around ? player.getBodyYaw() : base.getYaw());
        double seconds = (now % 60_000_000_000L) / 1_000_000_000.0;
        double distance = preferences.distance / 10.0;
        float scale = preferences.size / 100f;
        double eye = player.getEyeHeight();
        if (preferences.placement == PlayerPreferences.Placement.FIXED) {
            Location eyePosition = player.getEyeLocation();
            Vector direction = eyePosition.getDirection();
            Vector cameraUp = direction.clone().crossProduct(new Vector(Math.cos(angle), 0, Math.sin(angle))).normalize();
            Location target = eyePosition.add(direction.multiply(distance)).subtract(cameraUp.multiply(distance * 0.11));
            placeAt(current, target, activeText, scale, 255, true, lyricAudience);
            next.remove();
            trail.remove();
            return;
        }
        if (!preferences.animate) {
            place(current, base, activeText, scale, distance, angle + (around ? 1.85 : 0.25), eye + 0.06, 255, lyricAudience);
            place(next, base, previewText, scale * 0.75f, distance, angle - (around ? 2.20 : 0.30), eye - 0.56, 220, lyricAudience);
            trail.remove();
            return;
        }
        int side = (Math.max(activeIndex, upcoming - 1) & 1) == 0 ? 1 : -1;
        double sway = Math.sin(seconds * Math.PI * 0.6) * 0.10;
        double bob = Math.sin(seconds * Math.PI * 0.7) * 0.13;
        double arrival = active == null ? 1 : Math.clamp((position - active.start()) / 260.0, 0, 1);
        double ease = 1 - (1 - arrival) * (1 - arrival);
        double activeAngle = (around ? 1.90 : 0.29) + sway + 0.19 * (1 - ease);
        double previewAngle = (around ? 2.16 : 0.34) - sway;
        place(current, base, activeText, scale * (float) (0.88 + 0.12 * ease), distance,
            angle + side * activeAngle, eye + 0.13 + bob - 0.20 * (1 - ease),
            (int) (112 + 143 * ease), lyricAudience);
        place(next, base, previewText, scale * 0.72f, distance, angle - side * previewAngle, eye - 0.50 - bob, 205, lyricAudience);

        long trailAge = active == null ? Long.MAX_VALUE : position - active.start();
        if (activeIndex > 0 && trailAge < 950) {
            LyricsTrack.Line previous = playback.track.lines().get(activeIndex - 1);
            if (!LyricsTrack.isInstrumental(previous.text()) && active.start() - previous.end() <= 550) {
                double fade = trailAge / 950.0;
                Component afterimage = Component.text(previous.text(), preferences.color(LyricColor.MAIN, NamedTextColor.LIGHT_PURPLE));
                place(trail, base, afterimage, scale * (float) (0.76 - 0.12 * fade), distance,
                    angle - side * ((around ? 2.52 : 0.43) + 0.18 * fade), eye + 0.52 + 0.42 * fade + bob,
                    (int) (145 - 130 * fade), lyricAudience);
                return;
            }
        }
        trail.remove();
    }

    private void place(Slot slot, Location base, Component text, float scale, double radius, double angle, double height, int opacity, Set<Player> audience) {
        Location target = base.clone().add(-Math.sin(angle) * radius, height, Math.cos(angle) * radius);
        placeAt(slot, target, text, scale, opacity, false, audience);
    }

    private void placeAt(Slot slot, Location target, Component text, float scale, int opacity, boolean inView, Set<Player> audience) {
        if (EMPTY.equals(text)) {
            slot.remove();
            return;
        }
        if (!target.getWorld().isChunkLoaded(target.getBlockX() >> 4, target.getBlockZ() >> 4)) {
            slot.remove();
            return;
        }
        slot.update(target, text, scale, 0.5f, opacity, inView, audience);
    }

    private static Component withCaption(Component original, AiLyrics.Caption caption, PlayerPreferences preferences) {
        if (caption == null) return original;
        if (preferences.pronunciation && !caption.pronunciation().isBlank()) {
            original = original.append(Component.newline()).append(Component.text(caption.pronunciation(), preferences.color(LyricColor.PRONUNCIATION)));
        }
        if (preferences.translation && !caption.translation().isBlank()) {
            original = original.append(Component.newline()).append(Component.text(caption.translation(), preferences.color(LyricColor.TRANSLATION)));
        }
        return original;
    }

    private void updateBossBar(Player player, boolean shown, String label, BossBar.Color color) {
        if (!shown) {
            hideBossBar(player);
        } else if (bossBar == null) {
            bossBarLabel = label;
            bossBar = BossBar.bossBar(Component.text(label), 1.0f, color, BossBar.Overlay.PROGRESS);
            player.showBossBar(bossBar);
        } else if (!label.equals(bossBarLabel)) {
            bossBarLabel = label;
            bossBar.name(Component.text(label));
        }
        if (bossBar != null && bossBar.color() != color) bossBar.color(color);
    }

    private void hideBossBar(Player player) {
        if (bossBar == null) return;
        player.hideBossBar(bossBar);
        bossBar = null;
        bossBarLabel = null;
    }

    void clear(Player player) {
        hideBossBar(player);
        clear();
    }

    void clear() {
        title.remove();
        current.remove();
        next.remove();
        trail.remove();
    }

    private static Component highlight(LyricsTrack.Line line, long position, PlayerPreferences preferences) {
        TextColor main = preferences.color(LyricColor.MAIN);
        if (line.words().isEmpty()) return Component.text(line.text(), main);
        TextColor active = preferences.color(LyricColor.SYNC);
        TextColor elapsed = preferences.color(LyricColor.FILLED);
        var text = Component.text();
        for (int index = 0; index < line.words().size(); index++) {
            LyricsTrack.Word word = line.words().get(index);
            long following = index + 1 < line.words().size() ? line.words().get(index + 1).start() : line.end();
            long end = word.end() > word.start() ? word.end() : following;
            TextColor color = position < word.start() ? main : position < end ? active : elapsed;
            text.append(Component.text(word.text(), color));
        }
        return text.build();
    }

    private final class Slot {
        private final Set<Player> viewers = new HashSet<>();
        private TextDisplay entity;
        private Component text;
        private Location position;
        private float scale;
        private int opacity;

        void update(Location target, Component content, float size, float range, int alpha, boolean seeThrough, Set<Player> audience) {
            boolean spawned = entity == null || !entity.isValid() || entity.getWorld() != target.getWorld();
            viewers.removeIf(viewer -> {
                if (audience.contains(viewer)) return false;
                if (viewer.isOnline()) viewer.hideEntity(plugin, entity);
                return true;
            });
            if (spawned) {
                remove();
                entity = target.getWorld().spawn(target, TextDisplay.class, display -> {
                    display.setPersistent(false);
                    display.setVisibleByDefault(false);
                    display.setInvulnerable(true);
                    display.setGravity(false);
                    display.setSilent(true);
                    display.setBillboard(Display.Billboard.CENTER);
                    display.setBrightness(new Display.Brightness(15, 15));
                    display.setShadowed(true);
                    display.setSeeThrough(seeThrough);
                    display.setBackgroundColor(Color.fromARGB(0));
                    display.setLineWidth(230);
                    display.setViewRange(range);
                    display.setTeleportDuration(2);
                });
                position = target;
            } else if (position.distanceSquared(target) > 0.0001) {
                entity.teleport(target);
                position = target;
            }
            if (!Objects.equals(text, content)) {
                entity.text(content);
                text = content;
            }
            if (scale != size) {
                entity.setInterpolationDuration(spawned ? 0 : 2);
                entity.setInterpolationDelay(0);
                entity.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(size), new Quaternionf()));
                scale = size;
            }
            if (opacity != alpha) {
                entity.setTextOpacity((byte) alpha);
                opacity = alpha;
            }
            if (entity.isSeeThrough() != seeThrough) entity.setSeeThrough(seeThrough);
            for (Player viewer : audience) {
                if (viewers.add(viewer)) viewer.showEntity(plugin, entity);
            }
        }

        void remove() {
            if (entity != null) entity.remove();
            entity = null;
            viewers.clear();
            text = null;
            position = null;
            scale = 0;
            opacity = -1;
        }
    }
}
