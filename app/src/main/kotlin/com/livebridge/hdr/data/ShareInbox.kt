package com.livebridge.hdr.data

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 系统分享面板送进来的 URI。MainActivity 收到 ACTION_SEND / ACTION_SEND_MULTIPLE 后放这里，
 * 等用户同意隐私政策、界面创建好 ViewModel 后再导入，避免未同意前处理照片。
 */
object ShareInbox {
    private val _uris = MutableStateFlow<List<Uri>>(emptyList())
    val uris: StateFlow<List<Uri>> = _uris.asStateFlow()

    fun submit(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uris.update { current -> (current + uris).distinct() }
    }

    fun remove(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _uris.update { current -> current.filterNot { it in uris } }
    }

    fun clear() {
        _uris.value = emptyList()
    }
}
