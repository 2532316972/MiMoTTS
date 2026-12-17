package com.mimotts.core

import android.content.SharedPreferences
import java.util.HashMap

/**
 * 纯 JVM 测试用的极简 SharedPreferences fake。
 * 仅实现本测试用到的 API。
 */
class FakeSharedPreferences : SharedPreferences {

    private val values = HashMap<String, Any?>()

    override fun getBoolean(key: String, defValue: Boolean): Boolean {
        return values[key] as? Boolean ?: defValue
    }

    override fun getInt(key: String, defValue: Int): Int {
        return values[key] as? Int ?: defValue
    }

    override fun getString(key: String, defValue: String?): String? {
        return values[key] as? String ?: defValue
    }

    override fun edit(): SharedPreferences.Editor = FakeEditor()

    inner class FakeEditor : SharedPreferences.Editor {

        private val pending = HashMap<String, Any?>()
        private val removed = HashSet<String>()

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        override fun putString(key: String, value: String?): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        override fun remove(key: String): SharedPreferences.Editor {
            removed.add(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            values.clear()
            return this
        }

        override fun commit(): Boolean {
            removed.forEach { values.remove(it) }
            pending.forEach { (k, v) -> values[k] = v }
            return true
        }

        override fun apply() {
            commit()
        }

        // 写入方法均真实存储（曾把未用到的 putLong 等实现为空操作桩，导致依赖它的测试静默失败）
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor {
            pending[key] = value
            return this
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor {
            pending[key] = values
            return this
        }
    }

    // 未使用的方法
    override fun contains(key: String): Boolean = values.containsKey(key)
    override fun getAll(): MutableMap<String, *> = values
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getStringSet(key: String, defValue: MutableSet<String>?): MutableSet<String>? =
        values[key] as? MutableSet<String> ?: defValue
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
}