package com.mimotts.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedMapperTest {

    private val mapper = SpeedMapper()

    @Test
    fun `speed 10 returns normal rate 1_0x`() {
        assertEquals(1.0f, mapper.map(10), 0.001f)
    }

    @Test
    fun `speed 5 returns min rate 0_85x`() {
        assertEquals(0.85f, mapper.map(5), 0.001f)
    }

    @Test
    fun `speed 50 returns max rate 2_0x`() {
        assertEquals(2.0f, mapper.map(50), 0.001f)
    }

    @Test
    fun `speed 7 returns 0_91x in slow down zone`() {
        assertEquals(0.91f, mapper.map(7), 0.001f)
    }

    @Test
    fun `speed 20 returns 1_25x in speed up zone`() {
        assertEquals(1.25f, mapper.map(20), 0.001f)
    }

    @Test
    fun `speed below range is clamped to min`() {
        assertEquals(0.85f, mapper.map(0), 0.001f)
    }

    @Test
    fun `speed above official range is clamped to max`() {
        assertEquals(2.0f, mapper.map(85), 0.001f)
    }
}
