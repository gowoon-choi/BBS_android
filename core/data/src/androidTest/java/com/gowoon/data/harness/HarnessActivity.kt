package com.gowoon.data.harness

import android.app.Activity
import android.os.Bundle
import android.view.WindowManager

/** 하네스 실행 동안 테스트 프로세스를 foreground로 유지하기 위한 빈 화면 */
class HarnessActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 실행 도중 화면이 꺼져 background로 판단되지 않도록 켜 둔다.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}
