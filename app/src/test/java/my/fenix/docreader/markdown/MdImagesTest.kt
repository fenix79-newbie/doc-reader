package my.fenix.docreader.markdown

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Normalizer

private class Fake(
    override val name: String,
    private val kids: List<Fake>? = null,
    private val data: ByteArray? = null,
) : FsNode {
    override val isDirectory: Boolean get() = kids != null
    override fun children(): List<FsNode> = kids.orEmpty()
    override fun length(): Long = data?.size?.toLong() ?: 0
    override fun read(): ByteArray? = data
}

private fun dir(name: String, vararg k: Fake) = Fake(name, k.toList())
private fun file(name: String, data: ByteArray = byteArrayOf(1, 2, 3)) = Fake(name, null, data)

class MdImagesTest {
    private fun res(name: String): ByteArray = javaClass.classLoader!!.getResourceAsStream(name)!!.use { it.readBytes() }

    // ---- paths ----

    @Test fun resolvesPlainDotAndSubfolderPaths() {
        assertEquals(listOf("a.png"), MdPaths.resolve(emptyList(), "a.png"))
        assertEquals(listOf("a.png"), MdPaths.resolve(emptyList(), "./a.png"))
        assertEquals(listOf("img", "a.png"), MdPaths.resolve(emptyList(), "img/a.png"))
        assertEquals(listOf("docs", "img", "a.png"), MdPaths.resolve(listOf("docs"), "./img//a.png"))
        assertEquals(listOf("img", "a.png"), MdPaths.resolve(listOf("docs"), "../img/a.png"))
    }

    @Test fun decodesPercentEscapesAndChineseNames() {
        assertEquals(listOf("示例图片.png"), MdPaths.resolve(emptyList(), "示例图片.png"))
        assertEquals(listOf("示例图片.png"), MdPaths.resolve(emptyList(), "%E7%A4%BA%E4%BE%8B%E5%9B%BE%E7%89%87.png"))
        assertEquals(listOf("my pics", "a b.png"), MdPaths.resolve(emptyList(), "my%20pics/a%20b.png"))
        assertEquals(listOf("a+b.png"), MdPaths.resolve(emptyList(), "a+b.png"))
        assertEquals(listOf("a.png"), MdPaths.resolve(emptyList(), "a.png?raw=true#x"))
        assertEquals(listOf("img", "a.png"), MdPaths.resolve(emptyList(), "img\\a.png"))
        assertEquals(listOf("100%.png"), MdPaths.resolve(emptyList(), "100%.png")) // not a valid escape: kept as is
    }

    @Test fun refusesUrlsAbsolutePathsAndEscapes() {
        assertNull(MdPaths.resolve(emptyList(), "http://x.com/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "https://x.com/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "//x.com/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "ftp://x/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "file:///sdcard/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "content://x/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "data:image/png;base64,AAAA"))
        assertNull(MdPaths.resolve(emptyList(), "/sdcard/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "../a.png"))
        assertNull(MdPaths.resolve(listOf("d"), "../../a.png"))
        assertNull(MdPaths.resolve(emptyList(), "%2e%2e/a.png"))
        assertNull(MdPaths.resolve(emptyList(), "a%2Fb.png"))
        assertNull(MdPaths.resolve(emptyList(), ""))
        assertFalse(MdPaths.isLocal("HTTP://X/a.png"))
        assertTrue(MdPaths.isLocal("示例图片.png"))
    }

    // ---- SAF uris ----

    private val tree = "content://com.android.externalstorage.documents/tree/primary%3ADownload"

    @Test fun findsTheFolderOfADocumentInsideATree() {
        val rootDoc = "content://com.android.externalstorage.documents/document/primary%3ADownload%2F07-%E7%A4%BA%E4%BE%8B.md"
        assertEquals(emptyList<String>(), TreeDocs.relativeDir(tree, rootDoc))
        val deep = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fnotes%2F2026%2Fa.md"
        assertEquals(listOf("notes", "2026"), TreeDocs.relativeDir(tree, deep))
        val viaTree = "$tree/document/primary%3ADownload%2Fnotes%2Fa.md"
        assertEquals(listOf("notes"), TreeDocs.relativeDir(tree, viaTree))
        assertEquals("primary:Download", TreeDocs.treeIdOf(tree))
        assertEquals("primary:Download/notes/a.md", TreeDocs.docIdOf(viaTree))
    }

    @Test fun rootOfTheVolumeContainsEverything() {
        val vol = "content://com.android.externalstorage.documents/tree/primary%3A"
        val doc = "content://com.android.externalstorage.documents/document/primary%3ADocuments%2Fa.md"
        assertEquals(listOf("Documents"), TreeDocs.relativeDir(vol, doc))
    }

    @Test fun otherFoldersAreNotContained() {
        val doc = "content://com.android.externalstorage.documents/document/primary%3ADocuments%2Fa.md"
        assertNull(TreeDocs.relativeDir(tree, doc))
        assertTrue(TreeDocs.isKnownOutside(tree, doc))
        // a sibling with a common name prefix must not match
        val sibling = "content://com.android.externalstorage.documents/document/primary%3ADownloads2%2Fa.md"
        assertNull(TreeDocs.relativeDir(tree, sibling))
        // another provider: cannot tell, so it is not "known outside"
        val other = "content://com.android.providers.media.documents/document/document%3A1234"
        assertNull(TreeDocs.relativeDir(tree, other))
        assertFalse(TreeDocs.isKnownOutside(tree, other))
        assertFalse(TreeDocs.treeContains(tree, doc))
    }

    @Test fun downloadsProviderRawPathsMatchTheStorageTree() {
        val doc = "content://com.android.providers.downloads.documents/document/raw%3A%2Fstorage%2Femulated%2F0%2FDownload%2Fnotes%2Fa.md"
        assertEquals(listOf("notes"), TreeDocs.relativeDir(tree, doc))
    }

    @Test fun pickerHintPointsAtTheDocumentsFolder() {
        val doc = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fnotes%2Fa.md"
        assertEquals(TreeDocs.EXTERNAL to "primary:Download/notes", TreeDocs.parentDoc(doc))
        val top = "content://com.android.externalstorage.documents/document/primary%3Aa.md"
        assertEquals(TreeDocs.EXTERNAL to "primary:", TreeDocs.parentDoc(top))
        assertNull(TreeDocs.parentDoc("content://com.android.providers.media.documents/document/document%3A1"))
    }

    // ---- lookup in a tree ----

    @Test fun theSampleMarkdownAndItsPictureResolve() {
        val md = String(res("md/sample.md"), Charsets.UTF_8)
        val images = MdModel.imageSources(MdModel.parse(md))
        assertTrue(images.toString(), images.contains("示例图片.png"))
        val png = res("md/sample-image.png")
        val root = dir("Download", file("07-示例.md"), file("示例图片.png", png), dir("other"))
        val r = MdImageResolver(root, emptyList(), "07-示例.md").find(images.first { it.endsWith(".png") })
        assertTrue(r is ImageLookup.Found)
        assertArrayEquals(png, (r as ImageLookup.Found).node.read())
    }

    @Test fun findsImagesInSubfoldersAndAboveTheDocument() {
        val root = dir("R", dir("notes", file("a.md"), dir("img", file("图1.png"))), file("top.png"))
        val inNotes = MdImageResolver(root, listOf("notes"), "a.md")
        assertTrue(inNotes.find("img/%E5%9B%BE1.png") is ImageLookup.Found)
        assertTrue(inNotes.find("./img/图1.png") is ImageLookup.Found)
        assertTrue(inNotes.find("../top.png") is ImageLookup.Found)
        val missing = inNotes.find("img/none.png")
        assertEquals("notes/img/none.png", (missing as ImageLookup.NotFound).path)
        assertTrue(inNotes.find("https://x/a.png") is ImageLookup.NotLocal)
        assertTrue(inNotes.find("../../x.png") is ImageLookup.NotLocal)
    }

    @Test fun toleratesCaseAndUnicodeNormalisationDifferences() {
        val nfd = Normalizer.normalize("café.png", Normalizer.Form.NFD)
        val root = dir("R", file(nfd), file("Photo.PNG"))
        val r = MdImageResolver(root, emptyList(), "a.md")
        assertTrue(r.find("café.png") is ImageLookup.Found)
        assertTrue(r.find("photo.png") is ImageLookup.Found)
    }

    @Test fun unknownLocationFallsBackToSearchingForTheDocument() {
        // The provider gave no path, the user granted the top folder, the document lives in a subfolder.
        val root = dir("R", dir("books", dir("ch1", file("note.md"), file("p.png"))), file("p.png", byteArrayOf(9)))
        val r = MdImageResolver(root, null, "note.md").find("p.png")
        assertTrue(r is ImageLookup.Found)
        // the top-level p.png is found first (assumed root); a document-relative one is the fallback
        val root2 = dir("R", dir("books", dir("ch1", file("note.md"), file("p.png", byteArrayOf(7)))))
        val r2 = MdImageResolver(root2, null, "note.md").find("p.png") as ImageLookup.Found
        assertEquals(listOf("books", "ch1", "p.png"), r2.path)
    }

    @Test fun aGrantedSubFolderStillShowsPathsThatStartWithItsName() {
        // md sits next to the folder "images"; the user granted "images" itself.
        val root = dir("images", file("a.png"))
        val r = MdImageResolver(root, null, "note.md").find("images/a.png")
        assertNotNull((r as? ImageLookup.Found))
        assertEquals(listOf("a.png"), (r as ImageLookup.Found).path)
    }

    @Test fun collectsImageSourcesFromNestedBlocks() {
        val md = "![a](x.png)\n\n- item\n\n  ![b](y/z.png)\n\n> ![c](https://h/c.png)\n"
        val s = MdModel.imageSources(MdModel.parse(md))
        assertEquals(listOf("x.png", "y/z.png", "https://h/c.png"), s)
        assertEquals(listOf("x.png", "y/z.png"), s.filter { MdPaths.isLocal(it) })
    }
}
