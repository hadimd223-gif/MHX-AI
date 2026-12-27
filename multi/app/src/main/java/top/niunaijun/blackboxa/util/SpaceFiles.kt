package top.niunaijun.blackboxa.util

import android.app.AlertDialog
import android.content.Context
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.File

/** File manager for the virtual storage of one space. */
object SpaceFiles {
    fun open(context: Context, userId: Int) {
        val root = BEnvironment.getExternalUserDir(userId)
        root.mkdirs()
        show(context, root, root)
    }

    private fun show(context: Context, root: File, dir: File) {
        val files = dir.listFiles().orEmpty()
            .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        val names = files.map {
            if (it.isDirectory) "📁 ${it.name}" else "📄 ${it.name}  (${it.length() / 1024} KB)"
        }.toTypedArray()
        val builder = AlertDialog.Builder(context)
            .setTitle("/sdcard" + dir.path.removePrefix(root.path))
            .setItems(names) { _, i ->
                val file = files[i]
                if (file.isDirectory) show(context, root, file) else confirmDelete(context, root, file)
            }
            .setNegativeButton("Close", null)
        if (dir != root) {
            builder.setPositiveButton("Back") { _, _ -> show(context, root, dir.parentFile ?: root) }
        }
        builder.show()
    }

    private fun confirmDelete(context: Context, root: File, file: File) {
        AlertDialog.Builder(context)
            .setTitle(file.name)
            .setMessage("Delete this file?")
            .setPositiveButton("Delete") { _, _ ->
                file.delete()
                show(context, root, file.parentFile ?: root)
            }
            .setNegativeButton("Cancel") { _, _ -> show(context, root, file.parentFile ?: root) }
            .show()
    }
}
