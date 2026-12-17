package hooman.morphe.patches.tumblr.ads

import app.morphe.patcher.Fingerprint

// bg0.c0.b() is the timeline-object factory: it switches on each dashboard item's type and returns null
// to drop one. R8 renames the class and method, so pin by a string unique to this switch: the
// Vungle-branch cast-guard message. The patch reads the factory's second param (the rumblr
// TimelineObject), accessed positionally.
object TimelineObjectFactoryFingerprint : Fingerprint(
    strings = listOf(
        "null cannot be cast to non-null type com.tumblr.rumblr.model.advertising.VungleAdResponse",
    ),
)

// k60.d.a(), logged as "PostHelper", turns a single blog's post response (blog search, blog tags) into
// the list the timeline shows. It is the one list builder that adds the factory result above without a
// null check. Both strings are unique to this method.
object BlogPostListParserFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    strings = listOf("PostHelper", " is not a post!"),
)
