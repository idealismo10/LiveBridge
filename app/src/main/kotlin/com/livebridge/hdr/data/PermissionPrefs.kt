package com.livebridge.hdr.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 权限索权的冷却记录（金标联盟合规：拒绝后 48 小时内不再索权）。
 *
 * 系统授权框一旦被拒绝（或用户直接关掉），[markDenied] 记下时间；冷却期内
 * [canAsk] 返回 false，界面不能再弹系统授权框，只能引导用户去系统设置里手动开启。
 */
class PermissionPrefs(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _revision = MutableStateFlow(0)
    /**
     * 记录每变一次加一。界面 collect 它再读 [canAsk]，否则拒绝后不会触发重组，
     * 按钮会停在「授权」，等于冷却期内又索权了一次。
     */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    /** 能不能弹系统授权框：从未拒绝过，或上次拒绝已超过冷却期。 */
    fun canAsk(permission: String, nowMs: Long = System.currentTimeMillis()): Boolean =
        cooldownRemaining(permission, nowMs) <= 0L

    /** 距能再问还剩多少毫秒；可以问时为 0。 */
    fun cooldownRemaining(permission: String, nowMs: Long = System.currentTimeMillis()): Long {
        val deniedAt = prefs.getLong(key(permission), 0L)
        if (deniedAt <= 0L) return 0L
        return (deniedAt + COOLDOWN_MS - nowMs).coerceAtLeast(0L)
    }

    /** 系统授权框被拒绝时记一笔。 */
    fun markDenied(permission: String, nowMs: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(key(permission), nowMs).apply()
        _revision.value++
    }

    /** 授权成功后清掉记录。 */
    fun clear(permission: String) {
        prefs.edit().remove(key(permission)).apply()
        _revision.value++
    }

    private fun key(permission: String) = "denied_$permission"

    companion object {
        private const val PREFS = "livebridge_permission"

        /** 拒绝后的冷却时间：48 小时 */
        const val COOLDOWN_MS = 48L * 60 * 60 * 1000
    }
}
