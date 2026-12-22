package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ScreeningPolicyStoreTest {

    @Test
    fun `codec roundtrips lists and unknown caller policy`() {
        val policy =
            ScreeningPolicy(
                blacklist = setOf("+79260000001", "+79260000002"),
                whitelist = setOf("+74951202020"),
                unknownCallerPolicy = UnknownCallerPolicy.SILENCE,
            )
        val restored =
            ScreeningPolicy(
                blacklist = ScreeningPolicyCodec.decodeList(ScreeningPolicyCodec.encodeList(policy.blacklist)),
                whitelist = ScreeningPolicyCodec.decodeList(ScreeningPolicyCodec.encodeList(policy.whitelist)),
                unknownCallerPolicy = ScreeningPolicyCodec.decodeUnknown(policy.unknownCallerPolicy.name),
            )
        assertThat(restored).isEqualTo(policy)
    }

    @Test
    fun `codec tolerates blank and corrupted values`() {
        assertThat(ScreeningPolicyCodec.decodeList(null)).isEmpty()
        assertThat(ScreeningPolicyCodec.decodeList(" , +79260000001 ,,")).containsExactly("+79260000001")
        assertThat(ScreeningPolicyCodec.decodeUnknown(null)).isEqualTo(UnknownCallerPolicy.ALLOW)
        assertThat(ScreeningPolicyCodec.decodeUnknown("BROKEN")).isEqualTo(UnknownCallerPolicy.ALLOW)
        assertThat(ScreeningPolicyCodec.decodeUnknown("REJECT")).isEqualTo(UnknownCallerPolicy.REJECT)
    }

    @Test
    fun `in-memory storage saves and loads policy`() {
        val storage = InMemoryScreeningPolicyStorage()
        val policy = ScreeningPolicy(blacklist = setOf("+79111111111"), unknownCallerPolicy = UnknownCallerPolicy.REJECT)
        storage.save(policy)
        assertThat(storage.load()).isEqualTo(policy)
    }
}
