// SPDX-License-Identifier: AGPL-3.0-only

package cernunos.slimdeo.exposition.javafx;

import java.util.concurrent.Callable;
import javafx.concurrent.Task;

final class BackgroundTask {
    private BackgroundTask() { }

    static <T> Task<T> background(Callable<T> work) {
        return new Task<>() {
            @Override
            protected T call() throws Exception {
                return work.call();
            }
        };
    }
}
