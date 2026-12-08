package com.taxifriendlyaid.feature.profile.navigation

import com.taxifriendlyaid.feature.profile.driver.document.DocumentUploadViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

/** Navigation stores route properties under their names; the ViewModels read them back by those names. */
class ProfileDestinationsTest {
    @Test
    fun `document upload reads the property of its route`() {
        val descriptor = DocumentUploadDestination.serializer().descriptor
        assertEquals(
            setOf(DocumentUploadViewModel.TYPE_ARGUMENT),
            (0 until descriptor.elementsCount).map(descriptor::getElementName).toSet(),
        )
    }
}
