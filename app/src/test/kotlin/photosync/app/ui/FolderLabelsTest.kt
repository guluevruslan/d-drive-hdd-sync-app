package photosync.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import photosync.core.ItemState
import photosync.core.MediaItem

class FolderLabelsTest {

    private fun label(path: String) = folderLabel(path)

    @Test
    fun camera() {
        val l = label("DCIM/Camera/")
        assertEquals(FolderKind.CAMERA, l.kind)
        assertEquals(FolderGroup.PHONE, l.group)
        assertNull(l.app)
        assertEquals("DCIM/Camera", l.shortPath)
        assertEquals("Camera", l.last)
    }

    @Test
    fun screenshots() {
        val l = label("Pictures/Screenshots/")
        assertEquals(FolderKind.SCREENSHOTS, l.kind)
        assertEquals(FolderGroup.PHONE, l.group)
        assertNull(l.app)
    }

    @Test
    fun downloads() {
        val l = label("Download/")
        assertEquals(FolderKind.DOWNLOADS, l.kind)
        assertEquals(FolderGroup.PHONE, l.group)
        assertNull(l.app)
    }

    @Test
    fun other() {
        val l = label("Pictures/ChatGPT/")
        assertEquals(FolderKind.OTHER, l.kind)
        assertEquals("ChatGPT", l.last)
        assertEquals(FolderGroup.PHONE, l.group)
        assertNull(l.app)
    }

    @Test
    fun photosKeyword() {
        val l = label("Download/Photos/Photos/")
        assertEquals(FolderKind.PHOTOS, l.kind)
        assertEquals(FolderGroup.PHONE, l.group)
    }

    @Test
    fun whatsappImages() {
        val l = label("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/")
        assertEquals("WhatsApp", l.app)
        assertEquals(FolderKind.PHOTOS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
        assertEquals("WhatsApp/Media/WhatsApp Images", l.shortPath)
        assertEquals("WhatsApp Images", l.last)
    }

    @Test
    fun whatsappVideo() {
        val l = label("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/")
        assertEquals("WhatsApp", l.app)
        assertEquals(FolderKind.VIDEOS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
    }

    @Test
    fun whatsappDocuments() {
        val l = label("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Documents/")
        assertEquals("WhatsApp", l.app)
        assertEquals(FolderKind.DOCUMENTS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
    }

    @Test
    fun telegramImages() {
        val l = label("Android/media/org.telegram.messenger/Telegram/Telegram Images/")
        assertEquals("Telegram", l.app)
        assertEquals(FolderKind.PHOTOS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
        assertEquals("Telegram/Telegram Images", l.shortPath)
    }

    @Test
    fun telegramPictures() {
        val l = label("Pictures/Telegram/")
        assertEquals("Telegram", l.app)
        assertEquals(FolderKind.PHOTOS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
    }

    @Test
    fun whatsappMovies() {
        val l = label("Movies/WhatsApp/")
        assertEquals("WhatsApp", l.app)
        assertEquals(FolderKind.VIDEOS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
    }

    @Test
    fun telegramMovies() {
        val l = label("Movies/Telegram/")
        assertEquals("Telegram", l.app)
        assertEquals(FolderKind.VIDEOS, l.kind)
        assertEquals(FolderGroup.MESSENGERS, l.group)
    }

    @Test
    fun emptyPath() {
        val l = label("")
        assertEquals(FolderKind.ROOT, l.kind)
        assertEquals("", l.last)
        assertEquals("", l.shortPath)
        assertEquals(FolderGroup.PHONE, l.group)
        assertNull(l.app)
    }

    private fun item(id: Long, folder: String) = LibraryItem(
        item = MediaItem(
            id = id,
            name = "file$id.jpg",
            folder = folder,
            size = 100,
            modifiedMillis = id,
            takenMillis = null,
            addedMillis = id,
            mimeType = "image/jpeg",
        ),
        state = ItemState.PENDING,
    )

    @Test
    fun groupsOrderAndSorting() {
        val items = listOf(
            item(1, "Pictures/Telegram/"),
            item(2, "DCIM/Camera/"),
            item(3, "DCIM/Camera/"),
            item(4, "Pictures/Screenshots/"),
            item(5, "Pictures/Screenshots/"),
            item(6, "Pictures/Screenshots/"),
            item(7, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/"),
            item(8, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/"),
            item(9, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/"),
        )
        val groups = folderGroups(items)
        assertEquals(listOf(FolderGroup.PHONE, FolderGroup.MESSENGERS), groups.keys.toList())

        val phone = groups.getValue(FolderGroup.PHONE)
        assertEquals("DCIM/Camera/", phone.first().first)
        assertEquals(2, phone[0].second)
        assertEquals("Pictures/Screenshots/", phone[1].first)
        assertEquals(3, phone[1].second)
        assertEquals(2, phone.size)

        val messengers = groups.getValue(FolderGroup.MESSENGERS)
        assertEquals(
            listOf(
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/" to 2,
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/" to 1,
                "Pictures/Telegram/" to 1,
            ),
            messengers,
        )
    }

    @Test
    fun emptyGroupsOmitted() {
        val groups = folderGroups(listOf(item(1, "DCIM/Camera/")))
        assertEquals(setOf(FolderGroup.PHONE), groups.keys)
    }
}
