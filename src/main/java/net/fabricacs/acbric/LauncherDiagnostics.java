/* LauncherDiagnostics.java — 启动器本地诊断；普通界面不展示堆栈，导出只含有界日志，不收集存档。 */
package net.fabricacs.acbric;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.zip.*;

final class LauncherDiagnostics {
    private static final int LOG_LIMIT = 1024 * 1024;
    private static final long TOTAL_LIMIT = 10L * 1024 * 1024;
    private record NativeLog(byte[] data, String status) {}
    final Path directory;
    private Path last;
    LauncherDiagnostics(Path directory) throws IOException { this.directory = directory; Files.createDirectories(directory); }

    void record(Throwable error) {
        try {
            last = Files.createTempFile(directory, "error-", ".log");
            try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(last, StandardCharsets.UTF_8))) {
                out.println("Acbric " + ExternalLauncher.CORE_VERSION + " / " + Instant.now()); error.printStackTrace(out);
            }
        } catch (IOException ex) { error.addSuppressed(ex); error.printStackTrace(); }
    }

    String details() {
        try { return last == null ? "" : Files.readString(last); }
        catch (IOException ex) { return ex.toString(); }
    }

    void export(Path output, Path instance, Path dataDir) throws IOException {
        List<Path> roots = new ArrayList<>(); roots.add(directory);
        if (instance != null) roots.add(instance.resolve("logs/acbric/launcher"));
        NativeLog nativeLog = readNativeLog(dataDir);
        // CREATE_NEW 防止覆盖已有报告；只导出普通日志文件，不跟随目录链接。
        var stream = Files.newOutputStream(output, StandardOpenOption.CREATE_NEW);
        try (stream; var zip = new ZipOutputStream(stream)) {
            zip.putNextEntry(new ZipEntry("about.txt"));
            zip.write(("Acbric " + ExternalLauncher.CORE_VERSION
                    + "\nLocal launcher logs; may include local paths. No saves collected."
                    + "\nGame log.txt: " + nativeLog.status + "\n").getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
            long total = 0;
            if (nativeLog.data() != null) {
                zip.putNextEntry(new ZipEntry("logs/log.txt")); zip.write(nativeLog.data()); zip.closeEntry();
                total = nativeLog.data().length;
            }
            int count = 0;
            for (Path root : roots) {
                net.fabricacs.management.ModSelection.rejectLinks(root);
                if (!Files.isDirectory(root)) continue;
                List<Path> logs;
                try (var files = Files.list(root)) {
                    logs = files.filter(p -> p.getFileName().toString().endsWith(".log") && Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                            .sorted(Comparator.comparingLong(LauncherDiagnostics::modified).reversed()).limit(10).toList();
                }
                for (Path log : logs) {
                    net.fabricacs.management.ModSelection.rejectLinks(log);
                    // 读取有界快照，避免游戏同时追加日志导致报告无限膨胀。
                    byte[] data;
                    try (var input = Files.newInputStream(log, LinkOption.NOFOLLOW_LINKS)) { data = input.readNBytes(LOG_LIMIT); }
                    if (total + data.length > TOTAL_LIMIT) continue;
                    zip.putNextEntry(new ZipEntry("logs/" + (++count) + "-" + log.getFileName())); zip.write(data); zip.closeEntry(); total += data.length;
                }
            }
        } catch (IOException | RuntimeException ex) {
            // 只清理本次成功创建的未完成报告；CREATE_NEW 失败不触碰既有文件。
            try { Files.deleteIfExists(output); } catch (IOException cleanup) { ex.addSuppressed(cleanup); }
            throw ex;
        }
    }

    private static NativeLog readNativeLog(Path dataDir) {
        if (dataDir == null) return new NativeLog(null, "unavailable / 不可用");
        Path path = dataDir.resolve("log.txt");
        try {
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return new NativeLog(null, "unavailable / 不可用");
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] data = input.readNBytes(LOG_LIMIT + 1);
                if (data.length > LOG_LIMIT) {
                    return new NativeLog(Arrays.copyOf(data, LOG_LIMIT), "included, truncated to 1 MiB / 已包含，截断至 1 MiB");
                }
                return new NativeLog(data, "included / 已包含");
            }
        } catch (IOException | RuntimeException ex) {
            return new NativeLog(null, "unavailable / 不可用 (" + ex.getClass().getSimpleName() + ")");
        }
    }
    private static long modified(Path p) { try { return Files.getLastModifiedTime(p).toMillis(); } catch (IOException ex) { return 0; } }

    static String friendly(Throwable ex, boolean zh) {
        String text = ex.toString();
        if (text.contains("STEAM_GAME_NOT_REGISTERED")) return zh
                ? "当前游戏文件夹没有识别到 Steam App 342560 的安装记录。请从 Steam 安装并登录已购游戏后再使用 Steam 启动，或改用普通启动。"
                : "This game folder is not registered as Steam App 342560. Install and sign in to an owned copy in Steam, or use direct launch.";
        if (text.contains("STEAM_CONTEXT_INVALID")) return zh
                ? "这不是由 Steam 正版 App 342560 启动的游戏进程。请关闭游戏，再从 Acbric 点击“Steam 启动（正版）”。"
                : "This process was not launched by Steam App 342560. Close it and use Acbric's Steam launch button.";
        if (text.contains("STEAM_RUNTIME_INVALID")) return zh
                ? "Steam 启动需要完整的 Java 21 运行时。请重新解压带运行时的 Acbric 包。"
                : "Steam launch needs a complete Java 21 runtime. Extract a complete Acbric package again.";
        if (text.contains("STEAM_LAUNCH_")) return zh
                ? "无法通过 Steam 启动。请确认 Steam 已登录、App 342560 已安装且没有被其他进程占用。"
                : "Steam launch could not be started. Check that Steam is signed in, App 342560 is installed, and no other process is blocking it.";
        if (text.contains("BUSY")) return zh ? "游戏或更新程序正在使用这些文件。请关闭后重试。" : "The game or updater is using these files. Close it and try again.";
        if (text.contains("VANILLA_DATA_MISSING")) return zh ? "没有找到原版数据文件夹。请先在原版游戏中运行一次，再点一键同步；也可以选择环境隔离使用副本。" : "No vanilla data folder was found. Run the original game once, then select Sync now — or isolate this instance to use its own copies.";
        if (text.contains("VANILLA_DATA_READONLY") || text.contains("SHARED_DATA_UNAVAILABLE")) return zh ? "原版数据文件夹当前不可写。请检查权限，或选择环境隔离改用实例副本。" : "The vanilla data folder is not writable. Check permissions, or isolate this instance to use its own copies.";
        if (text.contains("ENVIRONMENT_CONFIG_INVALID")) return zh ? "已保存的数据环境配置无法读取。文件已保留，请导出诊断或选择环境隔离重建。" : "The saved environment configuration could not be read. The file is preserved; export diagnostics or isolate the instance again.";
        if (text.contains("DESIGN_SYNC_SHARED")) return zh ? "当前为共享模式，游戏已经直接读取原版设计，无需同步。可先在“环境隔离”中建立实例副本。" : "Shared mode already reads vanilla designs directly, so nothing needs to be synced. Create an isolated instance first.";
        if (text.contains("CACHE_TREE_INVALID")) return zh ? "纹理缓存里有链接或异常条目，无法安全清理。请检查缓存目录后重试。" : "The texture cache contains linked or unexpected items and cannot be cleared safely. Inspect the cache folder and try again.";
        if (text.contains("SYNC_LINK_UNSUPPORTED") || text.contains("SYNC_SOURCE_INVALID") || text.contains("SYNC_TARGET_INVALID"))
            return zh ? "原版数据里有链接或结构异常的条目，无法安全同步。请改成普通文件夹后重试。" : "The vanilla data contains linked or unexpected items that cannot be synced safely. Replace them with regular folders and try again.";
        if (text.contains("CONFIG_INVALID") || text.contains("ENTRY_MODIFIED") || text.contains("INSTANCE_NOT_FRESH"))
            return zh ? "已有配置无法安全读取。文件已保留，请在高级设置中检查原来的数据目录，或导出诊断寻求帮助。" : "Existing setup could not be read safely. Files are preserved. Check the original data folder in Advanced settings or export diagnostics for help.";
        if (text.contains("AccessDenied") || text.contains("PUBLISH_DENIED")) return zh ? "暂时无法保存配置。请稍后重试，仍然失败时可导出诊断信息。" : "Setup could not be saved. Try again shortly, or export diagnostics if this continues.";
        if (text.contains("INSTALL_") || text.contains("ARCHIVE_") || text.contains("CONFIG_MISSING") || text.contains("SETUP_REQUIRED"))
            return zh ? "此处没有找到可用的游戏。请选择完整的游戏文件夹。" : "A usable game installation was not found here. Select the complete game folder.";
        if (text.contains("BUNDLE_") || text.contains("CORE_")) return zh ? "启动器文件不完整或版本不一致。请重新解压完整的 Acbric 包。" : "Launcher files are incomplete or mismatched. Extract a complete Acbric package again.";
        return zh ? "这次操作没有完成。可以重试，或从帮助中导出诊断信息。" : "This operation could not be completed. Try again or export diagnostics from Help.";
    }
}
