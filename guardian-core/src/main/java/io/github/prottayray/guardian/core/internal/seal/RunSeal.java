package io.github.prottayray.guardian.core.internal.seal;

import io.github.prottayray.guardian.core.internal.key.KeyPurpose;
import io.github.prottayray.guardian.core.internal.key.KeyRing;
import io.github.prottayray.guardian.core.internal.key.KeyScope;
import io.github.prottayray.guardian.core.internal.run.FoundRun;
import io.github.prottayray.guardian.core.internal.run.Run;
import io.github.prottayray.guardian.core.internal.run.RunReference;

/**
 * Turns runs into encrypted texts and back, so that nobody can read or change them where they are kept. Texts of one
 * purpose or scope are worthless in every other one.
 */
public final class RunSeal {

    private final Cipher cipher;
    private final RunCodec codec;

    public RunSeal(KeyRing keyRing, KeyPurpose purpose, KeyScope scope) {
        this.cipher = new Cipher(keyRing, purpose, scope);
        this.codec = new RunCodec(scope);
    }

    public String seal(long flowId, Run run) {
        return cipher.encrypt(codec.write(flowId, run));
    }

    public String seal(long flowId, RunReference reference) {
        return cipher.encrypt(codec.write(flowId, reference));
    }

    /** Characters of the encrypted text. */
    public int sizeOf(long flowId, Run run) {
        return cipher.lengthFor(codec.write(flowId, run).length);
    }

    /** Returns a run or a reference to one. It can have expired. */
    public FoundRun open(long flowId, String text) throws UnreadableRunException {
        return codec.read(flowId, cipher.decrypt(text));
    }
}
