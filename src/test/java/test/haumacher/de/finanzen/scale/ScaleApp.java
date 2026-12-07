/*
 * Copyright (c) 2026 haumacher.de. All Rights Reserved
 */
package test.haumacher.de.finanzen.scale;

import java.nio.file.Files;
import java.nio.file.Path;

import com.top_logic.basic.thread.ThreadContext;
import com.top_logic.model.search.expr.config.SearchBuilder;
import com.top_logic.util.model.ModelService;

import haumacher.de.finanzen.importer.Fin;

/**
 * Starts the application like the launch configuration "Start Finanzen" and fills its database with
 * the books of {@link ScaleData#FULL}, if it has no account yet: for measuring the views in the
 * browser with a long history (<code>doc/performance.md</code>). All data is invented.
 *
 * <p>
 * Never run it on a database with real data: it is meant for a fresh checkout whose
 * <code>tmp/</code> is empty. The arguments are those of <code>com.top_logic.ide.jetty.Bootstrap</code>; the statement to import
 * for the measurement is written to the file named by the system property
 * <code>finanzen.scale.statement</code>.
 * </p>
 */
@SuppressWarnings("javadoc")
public class ScaleApp {

	public static void main(String[] args) throws Exception {
		Thread generator = new Thread(ScaleApp::fill, "scale-data");
		generator.setDaemon(true);
		generator.start();
		// The server is no dependency of the application, only of its start.
		Class.forName("com.top_logic.ide.jetty.Bootstrap").getMethod("main", String[].class).invoke(null, (Object) args);
	}

	private static void fill() {
		try {
			while (!ModelService.Module.INSTANCE.isActive() || !SearchBuilder.Module.INSTANCE.isActive()) {
				Thread.sleep(1000);
			}
			// The services depending on the model finish starting.
			Thread.sleep(15_000);
			ThreadContext.inSystemContext(ScaleApp.class, () -> {
				if (!Fin.all("Account").isEmpty()) {
					System.out.println("ScaleApp: the database has accounts, nothing generated.");
					return;
				}
				long start = System.currentTimeMillis();
				ScaleData.Books books = ScaleData.generate(ScaleData.FULL);
				System.out.println("ScaleApp: generated in " + (System.currentTimeMillis() - start) + " ms.");
				String file = System.getProperty("finanzen.scale.statement");
				if (file != null) {
					try {
						Files.write(Path.of(file), ScaleData.statement(books.balanceCents(), 30));
					} catch (java.io.IOException ex) {
						throw new java.io.UncheckedIOException(ex);
					}
				}
			});
		} catch (Throwable ex) {
			ex.printStackTrace();
		}
	}
}
