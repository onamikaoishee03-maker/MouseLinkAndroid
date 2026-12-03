package com.tuhinislam.mouselink

import com.tuhinislam.mouselink.ui.theme.MouseLinkIcons
import org.junit.Assert.assertTrue
import org.junit.Test

class IconsAndUiVerificationTest {

    @Test
    fun `all 44 custom MouseLink vector icons parse cleanly`() {
        val icons = listOf(
            MouseLinkIcons.Dashboard,
            MouseLinkIcons.Devices,
            MouseLinkIcons.Folder,
            MouseLinkIcons.ContentPaste,
            MouseLinkIcons.Settings,
            MouseLinkIcons.AspectRatio,
            MouseLinkIcons.Cable,
            MouseLinkIcons.Cancel,
            MouseLinkIcons.Cast,
            MouseLinkIcons.Close,
            MouseLinkIcons.ContentCopy,
            MouseLinkIcons.ContentPasteGo,
            MouseLinkIcons.CreateNewFolder,
            MouseLinkIcons.DeleteOutline,
            MouseLinkIcons.DeleteSweep,
            MouseLinkIcons.Dialpad,
            MouseLinkIcons.Download,
            MouseLinkIcons.DragIndicator,
            MouseLinkIcons.Edit,
            MouseLinkIcons.ExpandLess,
            MouseLinkIcons.ExpandMore,
            MouseLinkIcons.FolderOpen,
            MouseLinkIcons.Keyboard,
            MouseLinkIcons.LaptopWindows,
            MouseLinkIcons.Link,
            MouseLinkIcons.LinkOff,
            MouseLinkIcons.LockOpen,
            MouseLinkIcons.Mouse,
            MouseLinkIcons.OpenInNew,
            MouseLinkIcons.PanTool,
            MouseLinkIcons.Pause,
            MouseLinkIcons.PlayArrow,
            MouseLinkIcons.Refresh,
            MouseLinkIcons.ScreenRotation,
            MouseLinkIcons.Search,
            MouseLinkIcons.Send,
            MouseLinkIcons.SettingsEthernet,
            MouseLinkIcons.Share,
            MouseLinkIcons.TouchApp,
            MouseLinkIcons.Upload,
            MouseLinkIcons.Videocam,
            MouseLinkIcons.VideocamOff,
            MouseLinkIcons.Wifi,
            MouseLinkIcons.ZoomOutMap
        )
        assertTrue(icons.size == 44)
        icons.forEach { vec ->
            assertTrue("Empty icon name", vec.name.isNotBlank())
            assertTrue("Empty vector root for ${vec.name}", vec.root.size > 0)
        }
    }
}
