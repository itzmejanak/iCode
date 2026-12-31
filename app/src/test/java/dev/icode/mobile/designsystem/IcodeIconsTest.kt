package dev.icode.mobile.designsystem

import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.addPathNodes
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class IcodeIconsTest {
    @Test fun `the runtime's icon is the hexagon the design draws`() {
        val page = File("../design/purposed/Onboarding Screens Redesign.html").readText()
        val drawn = Regex("""cube: '<svg[^>]*><path d="([^"]+)"/></svg>'""").find(page)!!.groupValues[1]
        assertEquals(addPathNodes(drawn), (IcodeIcons.Runtime.root.single() as VectorPath).pathData)
    }

    /** `design/bubble/build.py` draws the icon from the pear's own outline; the app's is that drawing, path by path. */
    @Test fun `the assistant's icon is the pear the design draws`() {
        val svg = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("../design/bubble/all/pear-icon.svg")).documentElement
        val drawn = svg.getElementsByTagName("path").let { all -> List(all.length) { all.item(it) as Element } }
        val own = IcodeIcons.Assistant.root.map { it as VectorPath }
        assertEquals(drawn.size, own.size)
        drawn.zip(own).forEach { (path, ours) ->
            val name = path.getAttribute("d")
            assertEquals(name, addPathNodes(name), ours.pathData)
            assertEquals(name, path.getAttribute("fill") != "none", ours.fill != null)
            assertEquals(name, path.hasAttribute("stroke"), ours.stroke != null)
            if (ours.stroke != null) {
                assertEquals(name, path.getAttribute("stroke-width").toFloat(), ours.strokeLineWidth)
                assertEquals(name, path.getAttribute("stroke-linecap") == "round", ours.strokeLineCap == StrokeCap.Round)
            }
        }
    }
}
