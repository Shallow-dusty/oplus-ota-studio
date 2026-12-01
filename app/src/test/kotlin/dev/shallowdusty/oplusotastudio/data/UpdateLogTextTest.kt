package dev.shallowdusty.oplusotastudio.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UpdateLogTextTest {
    @Test fun `keeps the changelog but removes style script and template blocks`() {
        val html = """
            <!doctype html><HTML><HEAD><style>body{display:none}</style><title>Do not show</title></HEAD>
            <BODY><!-- hidden --><dl><dt>Security</dt><dd>August patch</dd></dl>
            <SCRIPT type="text/javascript">
              doNotRender()
            </SCRIPT><style scoped>body{color:green}</style><template>Hidden</template></BODY></HTML>
        """.trimIndent()
        assertEquals(
            "<!doctype html><HTML>\n<BODY><dl><p>Security</p><p>August patch</p></dl>\n</BODY></HTML>",
            stripLogMarkup(html),
        )
    }

    @Test fun `plain text unchanged apart from surrounding whitespace`() {
        assertEquals("New update\nSecurity < 12", updateLogText("  New update\nSecurity < 12  ", isHtml = false))
    }
}
