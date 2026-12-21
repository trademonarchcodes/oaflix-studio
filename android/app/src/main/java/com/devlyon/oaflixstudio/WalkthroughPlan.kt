package com.devlyon.oaflixstudio

internal val creatorWalkthroughSteps = listOf(
    WalkthroughProgress.Step("creator.dashboard","dashboard-opened"),
    WalkthroughProgress.Step("creator.my-content","own-content-loaded"),
    WalkthroughProgress.Step("creator.create","draft-created"),
    WalkthroughProgress.Step("creator.type","type-selected"),
    WalkthroughProgress.Step("creator.metadata","metadata-validated"),
    WalkthroughProgress.Step("creator.banners","poster-validated","backdrop-validated"),
    WalkthroughProgress.Step("creator.video","video-validated"),
    WalkthroughProgress.Step("creator.submit","submission-confirmed"),
    WalkthroughProgress.Step("creator.track-edit","status-loaded","edit-saved")
)
internal val adminWalkthroughSteps = listOf(
    WalkthroughProgress.Step("admin.dashboard","dashboard-opened"),
    WalkthroughProgress.Step("admin.content","content-loaded"),
    WalkthroughProgress.Step("admin.review","submission-loaded"),
    WalkthroughProgress.Step("admin.preview","preview-playing"),
    WalkthroughProgress.Step("admin.download","download-saved"),
    WalkthroughProgress.Step("admin.decision","decision-confirmed"),
    WalkthroughProgress.Step("admin.publish","publication-confirmed"),
    WalkthroughProgress.Step("admin.edit","edit-saved"),
    WalkthroughProgress.Step("admin.creators","creators-loaded"),
    WalkthroughProgress.Step("admin.analytics","analytics-loaded"),
    WalkthroughProgress.Step("admin.database","database-usage-refreshed")
)


/** A single source of readable instruction copy for the progress strip and Help Centre. */
internal data class WalkthroughTip(val title: String, val instruction: String)
internal fun walkthroughTip(step: String): WalkthroughTip = when (step) {
    "creator.dashboard" -> WalkthroughTip("Your dashboard", "Tap Open dashboard & refresh. Wait for your real Studio metrics to load.")
    "creator.my-content" -> WalkthroughTip("Find your submissions", "Open My Submissions. Wait for your drafts and review status to load; an empty list is okay.")
    "creator.create" -> WalkthroughTip("Start a draft", "Open Upload a movie from Submit. Your editable form is saved locally; nothing is published.")
    "creator.type" -> WalkthroughTip("Choose content type", "Select the type of content you plan to upload, then tap Confirm content type. Episodes and parts need a parent title.")
    "creator.metadata" -> WalkthroughTip("Enter title details", "Fill in the title, producer, synopsis and at least one genre. Scroll to Review & validate metadata and tap it.")
    "creator.banners" -> WalkthroughTip("Attach both artwork images", "Choose a portrait poster with the title, then a landscape backdrop without text. Wait for each file to validate.")
    "creator.video" -> WalkthroughTip("Attach the main video", "Tap Choose video file, select your MP4, WebM or MOV and wait for the app to validate it.")
    "creator.submit" -> WalkthroughTip("Submit for review", "Choose a preferred release date at least seven days ahead and attach all required assets. Submit only a real title you intend to send; otherwise skip this step.")
    "creator.track-edit" -> WalkthroughTip("Track and edit", "Open My Submissions, select an existing title and save an intentional edit. If you have no title to edit, skip this step.")
    "admin.dashboard" -> WalkthroughTip("Admin dashboard", "Tap Open dashboard & refresh. Wait for the live platform metrics.")
    "admin.content" -> WalkthroughTip("Find the catalogue", "Open Library and wait for its published titles and drafts to load.")
    "admin.review" -> WalkthroughTip("Inspect a submission", "In Reviews, open Inspect submission details and read the title, notes and status. Tap Reviewed. If the queue is empty, skip just this step.")
    "admin.preview" -> WalkthroughTip("Preview privately", "Find a submission with an uploaded video. Tap Preview uploaded video, let it play, then close the preview. Skip if no video is available.")
    "admin.download" -> WalkthroughTip("Download for review", "Choose an authorized review video, confirm the download and wait for Android to report success. Skip when no video is available.")
    "admin.decision" -> WalkthroughTip("Moderation decision", "Review a genuine pending title. Only approve or reject if you intended that real decision. Never change content merely to finish the guide; skip instead.")
    "admin.publish" -> WalkthroughTip("Publication controls", "In Library, view the publication control. Confirm a real change only when appropriate; otherwise skip.")
    "admin.edit" -> WalkthroughTip("Edit catalogue details", "Open an existing title and save an intentional metadata change. Skip if there is nothing to edit.")
    "admin.creators" -> WalkthroughTip("Creator memberships", "Open Creators and wait for the authorized membership list to load. No account changes are required.")
    "admin.analytics" -> WalkthroughTip("Audience analytics", "Open Analytics and wait for the audience metrics to load.")
    "admin.database" -> WalkthroughTip("Database management", "Open Database Management and tap Refresh usage to inspect the storage chart. This does not change data.")
    else -> WalkthroughTip("Interactive guide", "Follow the highlighted instruction. Pause or resume whenever you need.")
}
