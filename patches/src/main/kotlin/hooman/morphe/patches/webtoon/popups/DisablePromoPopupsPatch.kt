package hooman.morphe.patches.webtoon.popups

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch

private const val MANAGER = "Lcom/braze/ui/inappmessage/BrazeInAppMessageManager;"
private const val MESSAGE = "Lcom/braze/models/inappmessage/IInAppMessage;"

@Suppress("unused")
val disablePromoPopupsPatch = bytecodePatch(
    name = "Disable promo popups",
    description = "Stops the promotional popups WEBTOON shows over the app, like the \"Today's Unlock\" " +
        "one on launch. Coupon and event popups sent the same way are hidden too. Service notices and " +
        "update prompts still show.",
) {
    compatibleWith(
        Compatibility(
            name = "WEBTOON",
            packageName = "com.naver.linewebtoon",
            appIconColor = 0x00DC64,
            targets = listOf(AppTarget("3.9.5"), AppTarget("26.102.1"), AppTarget("26.121.2")),
        ),
    )

    execute {
        // These popups are Braze in-app messages, which the ad-free check never sees. addInAppMessage is
        // the only way a new message gets onto the display stack: the other pushes in this class put back
        // one that was already popped. Braze keeps these names, so they hold across all three versions.
        val addInAppMessage = mutableClassDefByOrNull(MANAGER)?.methods?.singleOrNull { method ->
            method.name == "addInAppMessage" &&
                method.returnType == "V" &&
                method.parameterTypes.map { it.toString() } == listOf(MESSAGE)
        } ?: throw PatchException(
            "WEBTOON: BrazeInAppMessageManager.addInAppMessage not found. The popup queue moved; re-derive.",
        )

        addInAppMessage.addInstructions(0, "return-void")
    }
}
