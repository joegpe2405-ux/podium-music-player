package androidx.activity.result

import androidx.activity.result.contract.ActivityResultContracts

/** What kind of media the picker offers. */
class PickVisualMediaRequest(val mediaType: ActivityResultContracts.PickVisualMedia.VisualMediaType = ActivityResultContracts.PickVisualMedia.ImageAndVideo)
