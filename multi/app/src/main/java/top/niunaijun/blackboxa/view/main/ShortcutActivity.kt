package top.niunaijun.blackboxa.view.main

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import top.niunaijun.blackbox.BlackBoxCore

/**
 *
 * @Description: 快捷方式跳转activity
 * @Author: wukaicheng
 * @CreateDate: 2022/2/11 23:13
 */
class ShortcutActivity:AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (getSharedPreferences("mhx", MODE_PRIVATE).getLong("until", 0) < System.currentTimeMillis()) {
            startActivity(android.content.Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        val pkg = intent.getStringExtra("pkg")
        val userID = intent.getIntExtra("userId",0)

        lifecycleScope.launch {
            BlackBoxCore.get().launchApk(pkg,userID)
            finish()
        }
    }
}