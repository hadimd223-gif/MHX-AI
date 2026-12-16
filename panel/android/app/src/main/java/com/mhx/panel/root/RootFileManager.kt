package com.mhx.panel.root

import com.topjohnwu.superuser.Shell
import java.io.File
import java.security.MessageDigest

/**
 * Safe root utility for app-managed files only.
 * All destination paths are constrained to /data/local/tmp/mhx-managed/.
 * Do not broaden this allowlist to protected third-party app/game directories.
 */
class RootFileManager(private val privateFilesDir: File) {
    private val root = "/data/local/tmp/mhx-managed"

    fun hasRoot(): Boolean = Shell.getShell().isRoot

    fun activate(relativePath: String, stagedFile: File, expectedSha256: String): Result<Unit> = runCatching {
        val target = safeTarget(relativePath)
        require(stagedFile.isFile) { "Staged file missing" }
        require(sha256(stagedFile).equals(expectedSha256, ignoreCase = true)) { "File checksum mismatch" }
        val backup = File(privateFilesDir, "mhx-backups/${relativePath.replace("/", "_")}.bak")
        backup.parentFile?.mkdirs()

        val shell = Shell.getShell()
        check(shell.isRoot) { "Root permission not granted" }
        val qTarget = quote(target)
        val qBackup = quote(backup.absolutePath)
        val qStaged = quote(stagedFile.absolutePath)
        val result = shell.newJob()
            .add("mkdir -p ${quote(root)}")
            .add("if [ -e $qTarget ] && [ ! -e $qBackup ]; then cp -p $qTarget $qBackup; fi")
            .add("install -m 600 $qStaged $qTarget")
            .exec()
        check(result.isSuccess) { result.err.joinToString("\n").ifBlank { "Root operation failed" } }
    }

    fun restore(relativePath: String): Result<Unit> = runCatching {
        val target = safeTarget(relativePath)
        val backup = File(privateFilesDir, "mhx-backups/${relativePath.replace("/", "_")}.bak")
        require(backup.isFile) { "No backup exists for this item" }
        val shell = Shell.getShell()
        check(shell.isRoot) { "Root permission not granted" }
        val result = shell.newJob()
            .add("cp -p ${quote(backup.absolutePath)} ${quote(target)}")
            .add("rm -f ${quote(backup.absolutePath)}")
            .exec()
        check(result.isSuccess) { result.err.joinToString("\n").ifBlank { "Restore failed" } }
    }

    private fun safeTarget(relative: String): String {
        require(relative.isNotBlank() && !relative.startsWith("/") && !relative.contains("..")) { "Invalid relative path" }
        val normalized = relative.replace('\\', '/')
        require(normalized.matches(Regex("[A-Za-z0-9._/-]+"))) { "Unsupported path characters" }
        return "$root/$normalized"
    }

    private fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
