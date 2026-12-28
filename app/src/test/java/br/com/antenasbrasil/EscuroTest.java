package br.com.antenasbrasil;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** O mesmo percurso no tema escuro, em classe separada para rodar em paralelo. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 34, qualifiers = "w400dp-h800dp-night-xhdpi")
public class EscuroTest {
    @Test public void telasEscuras() throws Exception { AppTest.percorrer("escuro-"); }
}
