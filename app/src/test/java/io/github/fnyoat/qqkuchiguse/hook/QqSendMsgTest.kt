/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package io.github.fnyoat.qqkuchiguse.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QqSendMsgTest {
    private class PublicContact
    private class OldContact
    private interface Callback

    @Suppress("UNUSED_PARAMETER")
    private class NewService {
        fun sendMsg(id: Long, peer: PublicContact, elements: ArrayList<*>, attrs: HashMap<*, *>, callback: Callback) {}
    }

    @Suppress("UNUSED_PARAMETER")
    private class OldService {
        fun sendMsg(id: Long, peer: OldContact, elements: ArrayList<*>, attrs: HashMap<*, *>, callback: Callback) {}
    }

    private fun loaderFor(service: Class<*>) = object : ClassLoader() {
        override fun loadClass(name: String): Class<*> = when (name) {
            "com.tencent.qqnt.kernel.api.impl.MsgService" -> service
            "com.tencent.qqnt.kernelpublic.nativeinterface.Contact" -> PublicContact::class.java
            "com.tencent.qqnt.kernel.nativeinterface.Contact" -> OldContact::class.java
            "com.tencent.qqnt.kernel.nativeinterface.IOperateCallback" -> Callback::class.java
            else -> super.loadClass(name)
        }
    }

    @Test
    fun resolvesTheContactDeclaredByEachServiceWhenBothContactClassesExist() {
        assertEquals(PublicContact::class.java, QqSendMsg.resolve(loaderFor(NewService::class.java)).parameterTypes[1])
        assertEquals(OldContact::class.java, QqSendMsg.resolve(loaderFor(OldService::class.java)).parameterTypes[1])
    }

    private class MsgElement(val textElement: Any?)
    private class TextElement(var content: String)
    private class OtherTextElement(initial: String) {
        var value = initial
            private set
        fun getContent() = value
        fun setContent(content: String) { value = content }
    }

    @Test
    fun sendsTextFromEachElementClassUsingItsOwnGettersAndSetters() {
        val text = TextElement("今天下午出门散步。")
        val other = OtherTextElement("明天早上去公园。")
        val ignored = TextElement("？")
        val elements = arrayListOf(MsgElement(text), MsgElement(null), MsgElement(other), MsgElement(ignored))
        KuchiguseCore.applyToSendMsgArgs(listOf(1L, null, elements, emptyMap<Any, Any>(), null))

        assertEquals("今天下午出门散步喵。", text.content)
        assertEquals("明天早上去公园喵。", other.value)
        assertEquals("？", ignored.content)
        assertTrue(KuchiguseCore.sendCallbackSeen)
        assertTrue(KuchiguseCore.sendTextWritten)
    }
}
