/* PlayerLauncherService.java — 玩家启动器流程：读取配置、自动检查保存、启动及本地维护交接。 */
package net.fabricacs.acbric;

import net.fabricacs.management.ModSelection;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

class PlayerLauncherService {
    record State(Path instance, Path game, boolean ready) {}
    record TextureCache(long files, long bytes) { boolean empty() { return files == 0 && bytes == 0; } }
    enum LaunchMode { DIRECT, STEAM }
    final Path bundle;
    PlayerLauncherService(Path bundle) { this.bundle = bundle.toAbsolutePath().normalize(); }

    State inspect() throws IOException {
        String binding = FrameworkEntry.read(bundle);
        Path instance = binding == null ? bundle.resolve("instances/default") : FrameworkEntry.resolve(bundle, binding);
        Optional<InstanceSetup.Saved> saved = binding == null ? InstanceSetup.loadSaved(instance) : Optional.of(InstanceSetup.read(instance));
        if (saved.isEmpty()) return new State(instance, null, false);
        var config = saved.orElseThrow();
        // 搬迁或游戏丢失时保留原实例，重新选游戏不会悄悄新建另一份存档目录。
        boolean ready = binding != null && config.framework().equals(bundle) && Files.isRegularFile(config.game().resolve("Airships.json"));
        return new State(instance, config.game(), ready);
    }

    List<Path> discover() { return SteamGameLocator.find(); }

    State configure(State state, Path game, String language) throws IOException {
        InstanceSetup.save(InstanceSetup.preview(bundle, game, state.instance(), language));
        return inspect();
    }

    int launch() throws IOException {
        State state = inspect();
        if (!state.ready()) throw new IOException("SETUP_REQUIRED");
        return ExternalLauncher.run(new String[]{"--game-dir", state.game().toString(), "--instance-dir", state.instance().toString()});
    }

    int launch(LaunchMode mode) throws IOException {
        if (mode == LaunchMode.DIRECT) return launch();
        State state = inspect();
        if (!state.ready()) throw new IOException("SETUP_REQUIRED");
        SteamLaunch.launch(bundle, state.game(), state.instance());
        return 0;
    }

    String language() throws IOException {
        Path file = bundle.resolve(".acbric-language"); ModSelection.rejectLinks(file);
        if (!Files.exists(file)) {
            String binding = FrameworkEntry.read(bundle);
            return binding == null ? "zh" : InstanceSetup.read(FrameworkEntry.resolve(bundle, binding)).language();
        }
        if (Files.size(file) > 16) throw new IOException("LANGUAGE_INVALID");
        String value = Files.readString(file).trim();
        if (!Set.of("zh", "en").contains(value)) throw new IOException("LANGUAGE_INVALID");
        return value;
    }

    void language(String value) throws IOException {
        if (!Set.of("zh", "en").contains(value)) throw new IOException("LANGUAGE_INVALID");
        Path file = bundle.resolve(".acbric-language"); ModSelection.rejectLinks(file);
        Path temp = Files.createTempFile(bundle, ".acbric-language-", ".tmp");
        try { Files.writeString(temp, value); Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        finally { Files.deleteIfExists(temp); }
    }

    /** 当前数据环境：默认共享（直接使用原版存档与模组），只有玩家主动隔离才使用实例副本。 */
    PlayerEnvironment.Layout environment(State state) throws IOException {
        requireReady(state);
        return PlayerEnvironment.read(state.instance(), bundle.resolve("mods"), state.game());
    }

    /** 一键同步：识别原版存档与模组目录并直接使用，不复制任何文件。 */
    PlayerEnvironment.Layout useVanillaData(State state) throws IOException {
        requireReady(state);
        PlayerEnvironment.Layout layout = PlayerEnvironment.shared(bundle.resolve("mods"), state.game());
        PlayerEnvironment.write(state.instance(), layout);
        return layout;
    }

    /** 环境隔离预览：只统计将要复制与移除的条目，供玩家确认后再执行。 */
    PlayerDataSync.Preview isolatePreview(State state) throws IOException {
        requireReady(state);
        return PlayerDataSync.preview(PlayerEnvironment.vanilla(state.instance(), state.game()),
                state.game(), state.instance(), bundle.resolve("mods"));
    }

    /** 环境隔离：先把原版数据镜像到实例副本，成功后再切换到隔离模式；失败仍保持共享。 */
    PlayerDataSync.Result isolate(State state) throws IOException {
        requireReady(state);
        Path vanilla = PlayerEnvironment.vanilla(state.instance(), state.game());
        PlayerDataSync.Result result = PlayerDataSync.sync(vanilla, state.game(), state.instance(), bundle.resolve("mods"));
        PlayerEnvironment.write(state.instance(), PlayerEnvironment.isolated(state.instance(), bundle.resolve("mods"), state.game()));
        return result;
    }

    /** 只同步设计：仅在隔离实例中可用，把原版的舰船、建筑和陆行舰单向镜像到实例并先备份。 */
    PlayerDataSync.Preview designsPreview(State state) throws IOException {
        requireReady(state);
        requireIsolated(state);
        return PlayerDataSync.preview(PlayerEnvironment.vanilla(state.instance(), state.game()),
                state.game(), state.instance(), bundle.resolve("mods"), PlayerDataSync.Scope.DESIGNS);
    }

    PlayerDataSync.Result syncDesigns(State state) throws IOException {
        requireReady(state);
        requireIsolated(state);
        Path vanilla = PlayerEnvironment.vanilla(state.instance(), state.game());
        return PlayerDataSync.sync(vanilla, state.game(), state.instance(), bundle.resolve("mods"), PlayerDataSync.Scope.DESIGNS);
    }

    /** 只读统计派生纹理缓存；真正清理时会在实例锁内重新扫描，避免游戏仍在使用映射文件。 */
    TextureCache textureCacheStats(State state) throws IOException {
        requireReady(state);
        return cacheStats(cacheEntries(cacheRoot(state)));
    }

    TextureCache clearTextureCache(State state) throws IOException {
        requireReady(state);
        Path root = cacheRoot(state);
        try (var lease = ExternalPreflight.InstanceLease.open(state.game(), state.instance())) {
            List<Path> entries = new ArrayList<>(cacheEntries(root));
            TextureCache stats = cacheStats(entries);
            entries.sort(Comparator.comparingInt(Path::getNameCount).reversed());
            for (Path entry : entries) {
                rejectCacheLink(entry);
                entry.toFile().setWritable(true);
                Files.deleteIfExists(entry);
            }
            return stats;
        }
    }

    private static Path cacheRoot(State state) {
        return state.instance().resolve("cache/game-textures/v1");
    }

    private static List<Path> cacheEntries(Path root) throws IOException {
        ModSelection.rejectLinks(root);
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return List.of();
        rejectCacheLink(root);
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) throw cacheInvalid(root);
        List<Path> entries = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attributes) throws IOException {
                rejectCacheLink(directory);
                entries.add(directory);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                rejectCacheLink(file);
                entries.add(file);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
                throw failure;
            }
        });
        return entries;
    }

    private static TextureCache cacheStats(Collection<Path> entries) throws IOException {
        long files = 0, bytes = 0;
        for (Path entry : entries) {
            var attributes = Files.readAttributes(entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attributes.isRegularFile()) { files++; bytes += attributes.size(); }
        }
        return new TextureCache(files, bytes);
    }

    private static void rejectCacheLink(Path path) throws IOException {
        var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (attributes.isSymbolicLink() || attributes.isOther()) throw cacheInvalid(path);
    }

    private static IOException cacheInvalid(Path path) {
        return ExternalGameInstallation.failure("CACHE_TREE_INVALID",
                "Texture cache contains an unexpected item: " + path,
                "纹理缓存包含链接或异常条目: " + path);
    }

    private void requireIsolated(State state) throws IOException {
        if (!environment(state).isolated()) throw new IOException("DESIGN_SYNC_SHARED");
    }

    private static void requireReady(State state) throws IOException {
        if (state == null || !state.ready()) throw new IOException("SETUP_REQUIRED");
    }

    /** 将维护脚本复制到临时目录；维护进程等待当前 JVM 退出后才申请独占锁。 */
    Path maintenance(Path archive, boolean restore, String language) throws IOException {
        if (!restore && (archive == null || !Files.isRegularFile(archive))) throw new IOException("PACKAGE_REQUIRED");
        Path job = Files.createTempDirectory("acbric-maintenance-ui-");
        for (String name : List.of("maintenance.ps1", "player-maintenance.ps1")) Files.copy(bundle.resolve(name), job.resolve(name));
        String json = "{\"target\":" + ExternalLaunchSettings.quote(bundle.toString())
                + ",\"archive\":" + ExternalLaunchSettings.quote(archive == null ? "" : archive.toAbsolutePath().toString())
                + ",\"restore\":" + restore + ",\"parent\":" + ProcessHandle.current().pid()
                + ",\"language\":" + ExternalLaunchSettings.quote(language) + "}";
        Files.writeString(job.resolve("request.json"), json, StandardCharsets.UTF_8);
        return job;
    }
}
