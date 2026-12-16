package com.competitivewords.app.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UsbHostAddressParseTest {
    private val d = UsbDirectTransport.DEFAULT_USB_TCP_PORT

    @Test
    fun acceptsBareAddressesAndTheHostsDisplayFormat() {
        assertEquals("192.168.42.129" to d, UsbDirectTransport.parseHostAndPort("192.168.42.129"))
        assertEquals("192.168.42.129" to 41234, UsbDirectTransport.parseHostAndPort(" 192.168.42.129:41234 "))
        assertEquals("fe80::1" to d, UsbDirectTransport.parseHostAndPort("fe80::1"))
        assertEquals("fe80::1" to 5000, UsbDirectTransport.parseHostAndPort("[fe80::1]:5000"))
        assertEquals("fe80::1" to d, UsbDirectTransport.parseHostAndPort("[fe80::1]"))
    }

    @Test
    fun rejectsBadPorts() {
        assertNull(UsbDirectTransport.parseHostAndPort("192.168.42.129:0"))
        assertNull(UsbDirectTransport.parseHostAndPort("192.168.42.129:70000"))
        assertNull(UsbDirectTransport.parseHostAndPort("[fe80::1]:abc"))
        assertNull(UsbDirectTransport.parseHostAndPort("[fe80::1]x"))
    }
}
