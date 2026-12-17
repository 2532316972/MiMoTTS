package com.mimotts.audio

/**
 * 将阅读 APP 传入的 speakSpeed 映射为音频变速倍率。
 *
 * 以官方版本为准：speed=10 对应 1.0x。
 * - 减速区间（speed < 10）：每减少 1，倍率降低 0.03
 * - 加速区间（speed > 10）：每增加 1，倍率提升 0.025
 * 结果会被限制在 [minRate, maxRate] 范围内，防止越界。
 * 二改版本（如 md3）传入 5~85 等多余范围时，超出官方区间部分直接钳位。
 */
class SpeedMapper(
    private val normalSpeed: Int = 10,
    private val normalRate: Float = 1.0f,
    private val slowDownStep: Float = 0.03f,
    private val speedUpStep: Float = 0.025f,
    private val minRate: Float = 0.85f,
    private val maxRate: Float = 2.0f
) {

    fun map(speed: Int): Float {
        val rate = if (speed <= normalSpeed) {
            normalRate + (speed - normalSpeed) * slowDownStep
        } else {
            normalRate + (speed - normalSpeed) * speedUpStep
        }
        return rate.coerceIn(minRate, maxRate)
    }
}
