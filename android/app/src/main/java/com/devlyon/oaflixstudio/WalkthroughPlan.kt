package com.devlyon.oaflixstudio

internal val creatorWalkthroughSteps = listOf(
    WalkthroughProgress.Step("creator.dashboard","dashboard-opened"),
    WalkthroughProgress.Step("creator.my-content","own-content-loaded"),
    WalkthroughProgress.Step("creator.create","draft-created"),
    WalkthroughProgress.Step("creator.type","type-selected"),
    WalkthroughProgress.Step("creator.video","video-validated"),
    WalkthroughProgress.Step("creator.banners","poster-validated","backdrop-validated"),
    WalkthroughProgress.Step("creator.metadata","metadata-validated"),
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

