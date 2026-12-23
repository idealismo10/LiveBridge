package com.livebridge.hdr.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 隐私政策 / 用户协议的同意状态（金标联盟合规：首启同意、随时可撤回）。
 *
 * [ConsentState.CURRENT_VERSION] 是政策文本的版本号：文本有实质变化时加一，
 * 用户下次打开要重新同意。没同意过（或撤回后）[ConsentState.acceptedCurrent] 为 false，
 * 界面停在同意页，不进入主界面。
 */
data class ConsentState(
    /** 用户对当前版本的政策作出过决定 */
    val decided: Boolean = false,
    val accepted: Boolean = false,
    /** 作出决定时的政策版本 */
    val version: Int = 0,
    val decidedAtMs: Long = 0L,
) {
    /** 当前版本的政策是否已同意 */
    val acceptedCurrent: Boolean get() = decided && accepted && version >= CURRENT_VERSION

    companion object {
        const val CURRENT_VERSION = 5
    }
}

/**
 * 同意状态存 SharedPreferences。
 * 读取在构造时同步做（文件只有几百字节）：异步读的话，冷启动第一帧可能先闪一下同意页。
 * 写入在 IO 线程。
 */
class ConsentStore(context: Context) {

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(load())
    val state: StateFlow<ConsentState> = _state.asStateFlow()

    /** 同意当前版本的政策。 */
    fun accept() = save(ConsentState(true, true, ConsentState.CURRENT_VERSION, System.currentTimeMillis()))

    /** 撤回同意：回到未决定状态，下次打开重新显示同意页。数据清除由调用方负责。 */
    fun withdraw() = save(ConsentState())

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(): ConsentState {
        val p = prefs()
        if (!p.getBoolean(KEY_DECIDED, false)) return ConsentState()
        return ConsentState(
            decided = true,
            accepted = p.getBoolean(KEY_ACCEPTED, false),
            version = p.getInt(KEY_VERSION, 0),
            decidedAtMs = p.getLong(KEY_AT, 0L),
        )
    }

    private fun save(next: ConsentState) {
        _state.value = next
        Thread {
            prefs().edit()
                .putBoolean(KEY_DECIDED, next.decided)
                .putBoolean(KEY_ACCEPTED, next.accepted)
                .putInt(KEY_VERSION, next.version)
                .putLong(KEY_AT, next.decidedAtMs)
                .apply()
        }.start()
    }

    private companion object {
        const val PREFS = "livebridge_consent"
        const val KEY_DECIDED = "decided"
        const val KEY_ACCEPTED = "accepted"
        const val KEY_VERSION = "version"
        const val KEY_AT = "decided_at"
    }
}
