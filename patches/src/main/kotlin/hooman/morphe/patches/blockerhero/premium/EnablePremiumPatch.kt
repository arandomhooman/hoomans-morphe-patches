package hooman.morphe.patches.blockerhero.premium

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

@Suppress("unused")
val enablePremiumPatch = bytecodePatch(
    name = "Enable Premium",
    description = "Unlocks BlockerHero's premium features without a subscription or Google sign-in, " +
        "like uninstall protection, focus mode, custom blocklists, daily and weekly time limits, " +
        "and more.",
) {
    compatibleWith(
        Compatibility(
            name = "BlockerHero",
            packageName = "com.blockerhero",
            appIconColor = 0x2D6CDF,
            targets = listOf(AppTarget("1.5.0")),
        ),
    )

    execute {
        // Force the live premium getter e(key, default) true for KEY_IS_PREMIUM. Hooking the read
        // rather than the stored value survives any Play Billing re-sync, but isn't enough alone.
        val method = PrefsGetBooleanFingerprint.method
        method.addInstructionsWithLabels(
            0,
            """
                const-string v0, "com.blockerhero.KEY_IS_PREMIUM"
                invoke-virtual {p1, v0}, Ljava/lang/String;->endsWith(Ljava/lang/String;)Z
                move-result v0
                if-eqz v0, :original
                const/4 v0, 0x1
                return v0
            """,
            ExternalLabel("original", method.getInstruction(0)),
        )

        // The feature gates read the cached isPremium off the PreferencesState snapshot, not the
        // getter above (that cache comes from the stored pref, false on a fresh install). Force it
        // on at the constructor: p2, the first boolean param, is isPremium.
        PrefsStateConstructorFingerprint.method.addInstructions(
            0,
            "const/4 p2, 0x1",
        )

        // Second gate: a Google login (l() = userId > 0) the re-signed app can't satisfy. Force it
        // true so the unlocked local features are usable.
        IsLoggedInFingerprint.method.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """,
        )

        // Premium toggles still sync and 401, spamming an "Unauthenticated" toast. The toast helper
        // is shared, so suppress only auth-error messages and leave every other toast alone.
        val toast = ShowToastFingerprint.method
        toast.addInstructionsWithLabels(
            0,
            """
                if-eqz p1, :show
                const-string v0, "uthenticat"
                invoke-virtual {p1, v0}, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
                move-result v0
                if-eqz v0, :show
                return-void
            """,
            ExternalLabel("show", toast.getInstruction(0)),
        )

        // Picking an accountability partner is only stored once the server accepts it, which needs a
        // real account. Time Delay and Myself run on the device, so store those (and removing a
        // partner) directly. Friend passes an email address and still goes to the server.
        val setPartner = SetPartnerFingerprint.method
        val code = setPartner.implementation!!.instructions.toList()
        fun reference(index: Int) = (code[index] as ReferenceInstruction).reference

        val keyIndex = code.indexOfFirst {
            ((it as? ReferenceInstruction)?.reference as? StringReference)?.string == PARTNER_KEY
        }
        val prefsField = reference(keyIndex - 1)
        val putString = reference(keyIndex + 1)
        val onDone = reference(code.indexOfFirst { it.opcode == Opcode.INVOKE_INTERFACE })

        // The first no-arg call on the view model shows the spinner. There v1 = partner,
        // v2 = Unit, v3 = view model, p1 = done callback, and v5/v6 are free.
        val showProgressIndex = code.indexOfFirst { it.opcode == Opcode.INVOKE_VIRTUAL }
        setPartner.addInstructionsWithLabels(
            showProgressIndex,
            """
                if-eqz v1, :local
                const-string v5, "@"
                invoke-virtual { v1, v5 }, Ljava/lang/String;->contains(Ljava/lang/CharSequence;)Z
                move-result v5
                if-nez v5, :server
                :local
                iget-object v5, v3, $prefsField
                const-string v6, "$PARTNER_KEY"
                invoke-virtual { v5, v6, v1 }, $putString
                invoke-interface { p1 }, $onDone
                return-object v2
            """,
            ExternalLabel("server", setPartner.getInstruction(showProgressIndex)),
        )
    }
}
