package vn.noithu.onetbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootShellTest {
    @Test fun shellProtocol() {
        RootCapture.shellCmd = "sh"
        assertTrue(RootCapture.run("id")!!.contains("uid="))
        assertEquals("a\nb\n", RootCapture.run("echo a; echo b"))
        assertEquals("x", RootCapture.run("printf x"))   // output không xuống dòng
        assertEquals("", RootCapture.run("true"))
        assertNull(RootCapture.run("sleep 3", 500))       // quá giờ → mở lại phiên
        assertEquals("ok\n", RootCapture.run("echo ok"))
        assertNull(RootCapture.run("exit 0"))              // phiên đóng
        assertEquals("again\n", RootCapture.run("echo again"))
    }
}
