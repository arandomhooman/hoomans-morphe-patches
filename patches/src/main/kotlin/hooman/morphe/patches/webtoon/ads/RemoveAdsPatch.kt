package hooman.morphe.patches.webtoon.ads

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef

@Suppress("unused")
val removeAdsPatch = bytecodePatch(
    name = "Remove ads",
    description = "Removes the ads WEBTOON shows while reading and browsing: the in-viewer top and end " +
        "ads, the home feed ads, and the title-page banner. Locked episodes (Fast Pass, Daily Pass, " +
        "coin-unlocked) are served by WEBTOON's servers and still need coins or a wait, so this does " +
        "not unlock them.",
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
        // Every ad surface (reader top/end, home feed, title-page banner) gates ad loading on one use
        // case: IsAdFreeUserUseCaseImpl = isLoggedIn() && adFreeBenefitCache.isActive(). Forcing it true
        // makes them all skip the ad, even logged out. The benefit is only written from the server
        // response, so a login or refresh can't reset it. (Splash ad is gated by onboarding, not this use
        // case, so it's out of scope.) R8 renames the method (invoke in 3.9.5, a in 26.x) and by 26.121.2
        // the class and its cache field type too, but the source file name survives in all of them.
        val useCase = mutableListOf<ClassDef>()
        classDefForEach { classDef ->
            if (classDef.sourceFile == "IsAdFreeUserUseCaseImpl.kt") useCase += classDef
        }

        val isAdFree = useCase.singleOrNull()?.let { mutableClassDefBy(it) }?.methods?.singleOrNull { method ->
            !AccessFlags.STATIC.isSet(method.accessFlags) &&
                method.returnType == "Z" &&
                method.parameterTypes.isEmpty()
        } ?: throw PatchException(
            "WEBTOON: expected one IsAdFreeUserUseCaseImpl class with one no-arg ()Z method, found " +
                "${useCase.size} class(es). The ad-free gate shape changed; re-derive before shipping.",
        )

        isAdFree.addInstructions(
            0,
            """
                const/4 v0, 0x1
                return v0
            """,
        )
    }
}
