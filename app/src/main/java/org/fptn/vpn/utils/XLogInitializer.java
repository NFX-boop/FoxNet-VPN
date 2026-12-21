/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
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
 *
 * Website: https://fptn.org
 */

package com.foxnet.app.utils;

import android.content.Context;

import com.elvishew.xlog.LogConfiguration;
import com.elvishew.xlog.XLog;
import com.elvishew.xlog.flattener.PatternFlattener;
import com.elvishew.xlog.printer.AndroidPrinter;
import com.elvishew.xlog.printer.Printer;
import com.foxnet.app.BuildConfig;
import com.elvishew.xlog.printer.file.FilePrinter;
import com.elvishew.xlog.printer.file.backup.NeverBackupStrategy;
import com.elvishew.xlog.printer.file.clean.FileLastModifiedCleanStrategy;
import com.elvishew.xlog.printer.file.naming.FileNameGenerator;

import com.foxnet.app.enums.AppLogLevel;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Builds the {@code XLog} configuration from the log level saved in {@link SharedPrefUtils}.
 * Called once from {@code App#onCreate} and again whenever the user changes the level in
 * Settings, so the new level takes effect immediately without an app restart.
 */
public final class XLogInitializer {
    private XLogInitializer() {
    }

    public static void init(Context context) {
        File logDir = new File(context.getFilesDir(), "logs2");
        if (!logDir.exists()) {
            logDir.mkdirs();
        }
        String logPath = logDir.getAbsolutePath() + File.separator;

        PatternFlattener flattener = new PatternFlattener("{d yyyy-MM-dd HH:mm:ss.SSS}|{l}|{t}|{m}");

        AppLogLevel level = SharedPrefUtils.getLogLevel(context);
        LogConfiguration config = new LogConfiguration.Builder()
                .logLevel(level.getXLogLevel())
                .tag("FPTN")
                .build();

        FilePrinter filePrinter = new FilePrinter.Builder(logPath)
                .fileNameGenerator(new DateLogFileNameGenerator())
                .backupStrategy(new NeverBackupStrategy())
                .cleanStrategy(new FileLastModifiedCleanStrategy(7L * 24 * 60 * 60 * 1000))
                .flattener(flattener)
                .build();
        AndroidPrinter androidPrinter = new AndroidPrinter();
        Printer privatePrinter = (priority, tag, message) -> {
            // Keep lists, destination addresses, hostnames and application IDs out of retained logs.
            if (message == null || "SharedPrefUtils".equals(tag) || "TokenUtils".equals(tag)) return;
            if ("DomainBlocker".equals(tag) && message.startsWith("Blocked ")) return;
            if ("Splitter".equals(tag) && (message.contains("address=") || message.contains("ignoring "))) return;
            if ("TcpRelay".equals(tag) || "UdpRelay".equals(tag)) {
                if (priority < com.elvishew.xlog.LogLevel.WARN) return;
                message = "Relay error";
            }
            if (message.contains("[pkg=")) return;
            // Do not let untrusted multi-line text manufacture diagnostic records.
            String single = message.replace('\n', ' ').replace('\r', ' ');
            filePrinter.println(priority, tag, single);
            androidPrinter.println(priority, tag, single);
        };
        XLog.init(config, privatePrinter);
        NetDiag.info("app build=%d sdk=%d level=%s elapsedMs=%d", BuildConfig.VERSION_CODE,
                android.os.Build.VERSION.SDK_INT, level, android.os.SystemClock.elapsedRealtime());
    }

    /**
     * Same naming scheme as XLog's {@code DateFileNameGenerator} (one file per calendar day),
     * but with a {@code .log} extension so shared/exported files aren't extension-less.
     */
    private static final class DateLogFileNameGenerator implements FileNameGenerator {

        private final ThreadLocal<SimpleDateFormat> localDateFormat = ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd", Locale.US));

        @Override
        public boolean isFileNameChangeable() {
            return true;
        }

        @Override
        public String generateFileName(int logLevel, long timestamp) {
            SimpleDateFormat sdf = localDateFormat.get();
            sdf.setTimeZone(TimeZone.getDefault());
            return sdf.format(new Date(timestamp)) + ".log";
        }
    }

    /**
     * Deletes every file in the log directory, then re-inits XLog so it opens a fresh file
     * instead of continuing to write to the now-deleted (and thus invisible) one.
     */
    public static void clearLogs(Context context) {
        File logDir = new File(context.getFilesDir(), "logs2");
        File[] files = logDir.listFiles();
        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }
        File[] snapshots = new File(context.getCacheDir(), "diagnostics").listFiles();
        if (snapshots != null) {
            for (File snapshot : snapshots) snapshot.delete();
        }
        init(context);
    }
}
