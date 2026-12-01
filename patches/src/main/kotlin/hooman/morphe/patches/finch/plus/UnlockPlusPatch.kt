package hooman.morphe.patches.finch.plus

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.rawResourcePatch

// Finch is a Flutter app, so the Plus entitlement logic is AOT-compiled into lib/arm64-v8a/libapp.so,
// not the DEX. Plus is a client-cached RevenueCat entitlement: CustomerInfo comes back from the
// server, but the on-device code maps it to a local state string and then ~83 caller files gate
// features by calling isUserSubscribed(). There is no separate cached "plus" boolean that skips that
// call, so the master chokepoint is isUserSubscribed() in
// finch/model/subscription_user/subscription_user.dart. Forcing it true lights every client gate at
// once.
//
// isUserSubscribed() first reads an overrideable bool? setting (an employee/debug override); if that
// is non-null it returns it, otherwise it runs an OR-chain over isSponsorshipActive /
// isUserSponsoredSubscriber / isUserInFreePreview / isUserPayingSubscriber / getEntitlement status.
// Forcing it true at the entry short-circuits the whole chain.
//
// We also force getUserSubscriptionState() to return "yearly". A few surfaces (the sponsored raffle,
// sponsor state, the Finch Plus settings screen, the settings screen, and the "active" badge) read
// the tier string directly via isUserPayingSubscriber() / getUserSubscriptionState() rather than
// through isUserSubscribed(), so this covers them too. isUserPayingSubscriber() does
// getUserSubscriptionState().startsWith("monthly"/"yearly"), so "yearly" flips it.
//
// Both overwrites are length preserving and built only from instructions the functions already emit
// (the true constant, the function's own frame teardown, and the function's own "yearly" load from
// the object pool). No new bl and no new pool materialization, which is the relocation class most
// likely to crash at runtime. The bytes are machine code, so offsets and the object-pool slot shift
// between releases; each supported build carries its own signatures and must be re-derived per
// version with Blutter (or a Dart AOT snapshot parser such as AOTopsy).
@Suppress("unused")
val unlockPlusPatch = rawResourcePatch(
    name = "Unlock Plus",
    description = "Unlocks Finch Plus features without a subscription, including the Plus shop items, " +
        "extra themes and customization, seasonal event tiers, the monthly recap, and Plus insights. " +
        "It also clears the upgrade prompts. This is the arm64 build. Cloud backup and cross-device " +
        "sync run on Finch's own servers and still need the real subscription. " +
        "Re-signing breaks Google sign-in, so log in with email instead.",
) {
    compatibleWith(
        Compatibility(
            name = "Finch",
            packageName = "com.finch.finch",
            appIconColor = 0xBFC2D0,
            targets = listOf(AppTarget("3.73.236"), AppTarget("3.73.243")),
        ),
    )

    execute {
        val libPath = "lib/arm64-v8a/libapp.so"
        val lib = get(libPath)
        if (!lib.exists()) {
            throw PatchException(
                "$libPath not found in the APK. This targets the arm64 Finch 3.73.236 and 3.73.243 " +
                    "builds; apk-pure/apkmirror often serve a v7a-only bundle, so apply this to a merged " +
                    "arm64 universal built from a Play Store .apks export or the xapk/apkm split bundle " +
                    "(it carries split_config.arm64_v8a.apk). Merge it to a universal with APKEditor m first.",
            )
        }

        val bytes = lib.readBytes()

        // isUserSubscribed() overwrite: a constant-true return, identical across builds. The teardown
        // restores SP from fp (mov x15, x29), so skipping the never-taken AllocStack balances the frame.
        // Everything after the ret is unreachable dead code.
        //   add  x0, x22, #0x20            ; true (x22 is the null register, +0x20 = true)
        //   mov  x15, x29                  ; LeaveFrame
        //   ldp  x29, x30, [x15], #0x10
        //   ret
        val isUserSubscribedOverwriteAt = 8
        val isUserSubscribedOverwrite = intArrayOf(
            0xc0, 0x82, 0x00, 0x91,
            0xef, 0x03, 0x1d, 0xaa,
            0xfd, 0x79, 0xc1, 0xa8,
            0xc0, 0x03, 0x5f, 0xd6,
        ).map { it.toByte() }.toByteArray()

        // Each supported build: the two prologue signatures plus the build-specific "yearly" overwrite.
        // isUserSubscribed's overwrite is shared (above); getUserSubscriptionState's overwrite re-loads
        // "yearly" from that build's object-pool slot. Both signatures are unique to their build, so we
        // apply whichever pair matches uniquely.
        val builds = listOf(
            FinchBuild(
                version = "3.73.236",
                isUserSubscribedSig = intArrayOf(
                    // isUserSubscribed() @ 0x18ff8f4. Span: entry through the <bool?> type-args load.
                    0xfd, 0x79, 0xbf, 0xa9, // stp  x29, x30, [x15, #-0x10]!
                    0xfd, 0x03, 0x0f, 0xaa, // mov  x29, x15
                    0xef, 0x81, 0x00, 0xd1, // sub  x15, x15, #0x20
                    0x50, 0x27, 0x40, 0xf9, // ldr  x16, [x26, #0x48]   THR::stack_limit
                    0xff, 0x01, 0x10, 0xeb, // cmp  x15, x16
                    0xe9, 0x09, 0x00, 0x54, // b.ls #0x18ffa44
                    0x40, 0x3f, 0x40, 0xf9, // ldr  x0, [x26, #0x78]    THR::field_table_values
                    0x00, 0xfc, 0x5b, 0xf9, // ldr  x0, [x0, #0x37f8]
                    0x50, 0x4b, 0x40, 0xf9, // ldr  x16, [x26, #0x90]   THR::sentinel
                    0x1f, 0x00, 0x10, 0x6b, // cmp  w0, w16
                    0x61, 0x00, 0x00, 0x54, // b.ne #0x18ff928
                    0x62, 0x47, 0x56, 0xf9, // ldr  x2, [x27, #0x2c88]  finchSettingsManager
                    0xe2, 0x8e, 0x5d, 0x94, // bl   InitLateFinalStaticFieldStub
                    0x70, 0x8f, 0x66, 0xf9, // ldr  x16, [x27, #0x4d18] <bool?> type args (pp+0x4d18)
                ).map { it.toByte() }.toByteArray(),
                getStateSig = intArrayOf(
                    // getUserSubscriptionState() @ 0x18ff850. Span: entry through the "8LLJTDVPH1" load.
                    0xfd, 0x79, 0xbf, 0xa9, // stp  x29, x30, [x15, #-0x10]!
                    0xfd, 0x03, 0x0f, 0xaa, // mov  x29, x15
                    0xef, 0x61, 0x00, 0xd1, // sub  x15, x15, #0x18
                    0x50, 0x27, 0x40, 0xf9, // ldr  x16, [x26, #0x48]   THR::stack_limit
                    0xff, 0x01, 0x10, 0xeb, // cmp  x15, x16
                    0x49, 0x04, 0x00, 0x54, // b.ls #0x18ff8ec
                    0x7c, 0x66, 0xec, 0x97, // bl   getAccountId
                    0x01, 0xf0, 0x5f, 0xf8, // ldur x1, [x0, #-1]
                    0x21, 0x7c, 0x4c, 0xd3, // ubfx x1, x1, #0xc, #0x14
                    0x70, 0x9f, 0x41, 0x91, // add  x16, x27, #0x67, lsl #12
                    0x10, 0x1e, 0x41, 0xf9, // ldr  x16, [x16, #0x238]  "8LLJTDVPH1" (pp+0x67238)
                ).map { it.toByte() }.toByteArray(),
                getStateOverwrite = intArrayOf(
                    // Constant-"yearly" return: "yearly" at pp+0x67240 (the function's own "yearly" path).
                    0x60, 0x9f, 0x41, 0x91, // add  x0, x27, #0x67, lsl #12
                    0x00, 0x20, 0x41, 0xf9, // ldr  x0, [x0, #0x240]     "yearly"
                    0xef, 0x03, 0x1d, 0xaa, // mov  x15, x29
                    0xfd, 0x79, 0xc1, 0xa8, // ldp  x29, x30, [x15], #0x10
                    0xc0, 0x03, 0x5f, 0xd6, // ret
                ).map { it.toByte() }.toByteArray(),
            ),
            FinchBuild(
                version = "3.73.243",
                isUserSubscribedSig = intArrayOf(
                    // isUserSubscribed() @ 0x15fa184. Same span as 3.73.236, new offsets.
                    0xfd, 0x79, 0xbf, 0xa9, // stp  x29, x30, [x15, #-0x10]!
                    0xfd, 0x03, 0x0f, 0xaa, // mov  x29, x15
                    0xef, 0x81, 0x00, 0xd1, // sub  x15, x15, #0x20
                    0x50, 0x27, 0x40, 0xf9, // ldr  x16, [x26, #0x48]   THR::stack_limit
                    0xff, 0x01, 0x10, 0xeb, // cmp  x15, x16
                    0x49, 0x0a, 0x00, 0x54, // b.ls #0x15fa2e0
                    0x40, 0x3f, 0x40, 0xf9, // ldr  x0, [x26, #0x78]    THR::field_table_values
                    0x00, 0x30, 0x5c, 0xf9, // ldr  x0, [x0, #0x3860]
                    0x50, 0x4b, 0x40, 0xf9, // ldr  x16, [x26, #0x90]   THR::sentinel
                    0x1f, 0x00, 0x10, 0x6b, // cmp  w0, w16
                    0x61, 0x00, 0x00, 0x54, // b.ne #0x15fa1b8
                    0x62, 0x3f, 0x56, 0xf9, // ldr  x2, [x27, #0x2c78]  finchSettingsManager
                    0x11, 0x0b, 0x70, 0x94, // bl   InitLateFinalStaticFieldStub
                    0x70, 0x2f, 0x6a, 0xf9, // ldr  x16, [x27, #0x5458] <bool?> type args (pp+0x5458)
                ).map { it.toByte() }.toByteArray(),
                getStateSig = intArrayOf(
                    // getUserSubscriptionState() @ 0x15faed8. Span: entry through the "8LLJTDVPH1" load.
                    0xfd, 0x79, 0xbf, 0xa9, // stp  x29, x30, [x15, #-0x10]!
                    0xfd, 0x03, 0x0f, 0xaa, // mov  x29, x15
                    0xef, 0x61, 0x00, 0xd1, // sub  x15, x15, #0x18
                    0x50, 0x27, 0x40, 0xf9, // ldr  x16, [x26, #0x48]   THR::stack_limit
                    0xff, 0x01, 0x10, 0xeb, // cmp  x15, x16
                    0x89, 0x04, 0x00, 0x54, // b.ls #0x15faf7c
                    0xca, 0x5a, 0xfb, 0x97, // bl   getAccountId
                    0x01, 0xf0, 0x5f, 0xf8, // ldur x1, [x0, #-1]
                    0x21, 0x7c, 0x4c, 0xd3, // ubfx x1, x1, #0xc, #0x14
                    0x70, 0xa7, 0x41, 0x91, // add  x16, x27, #0x69, lsl #12
                    0x10, 0x22, 0x42, 0xf9, // ldr  x16, [x16, #0x440]  "8LLJTDVPH1" (pp+0x69440)
                ).map { it.toByte() }.toByteArray(),
                getStateOverwrite = intArrayOf(
                    // Constant-"yearly" return: "yearly" at pp+0x69448.
                    0x60, 0xa7, 0x41, 0x91, // add  x0, x27, #0x69, lsl #12
                    0x00, 0x24, 0x42, 0xf9, // ldr  x0, [x0, #0x448]     "yearly"
                    0xef, 0x03, 0x1d, 0xaa, // mov  x15, x29
                    0xfd, 0x79, 0xc1, 0xa8, // ldp  x29, x30, [x15], #0x10
                    0xc0, 0x03, 0x5f, 0xd6, // ret
                ).map { it.toByte() }.toByteArray(),
            ),
        )

        // Find the build whose two signatures both match uniquely. Both signatures are mandatory: a
        // missing signature (or an input that matches neither build) fails loud rather than applying a
        // partial unlock. findUnique throws if a signature matches more than once.
        val match = builds.firstNotNullOfOrNull { build ->
            val isSubAt = bytes.findUnique(build.isUserSubscribedSig) ?: return@firstNotNullOfOrNull null
            val getStateAt = bytes.findUnique(build.getStateSig) ?: return@firstNotNullOfOrNull null
            Triple(build, isSubAt, getStateAt)
        } ?: throw PatchException(
            "Finch Plus signatures not found in $libPath. This patch targets Finch 3.73.236 and " +
                "3.73.243 (arm64); a different build shifts these offsets and the object-pool slots, " +
                "so the signatures must be re-derived with Blutter.",
        )

        val (build, isSubAt, getStateAt) = match
        isUserSubscribedOverwrite.forEachIndexed { i, b -> bytes[isSubAt + isUserSubscribedOverwriteAt + i] = b }
        build.getStateOverwrite.forEachIndexed { i, b -> bytes[getStateAt + isUserSubscribedOverwriteAt + i] = b }

        lib.writeBytes(bytes)
    }
}

// One supported Finch build: the two function-entry signatures and the build-specific "yearly"
// object-pool overwrite. isUserSubscribed's constant-true overwrite is shared across builds.
private data class FinchBuild(
    val version: String,
    val isUserSubscribedSig: ByteArray,
    val getStateSig: ByteArray,
    val getStateOverwrite: ByteArray,
)

// Returns the single start index of [pattern], or null if absent. Throws on more than one match: an
// ambiguous machine-code signature is too weak to overwrite blindly.
private fun ByteArray.findUnique(pattern: ByteArray): Int? {
    var found: Int? = null
    val last = size - pattern.size
    outer@ for (i in 0..last) {
        for (j in pattern.indices) {
            if (this[i + j] != pattern[j]) continue@outer
        }
        if (found != null) {
            throw PatchException("Finch Plus signature is ambiguous (matched more than once).")
        }
        found = i
    }
    return found
}
