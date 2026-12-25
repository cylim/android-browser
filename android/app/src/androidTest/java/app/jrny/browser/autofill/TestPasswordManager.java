package app.jrny.browser.autofill;

import android.app.assist.AssistStructure;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.service.autofill.SaveRequest;
import android.util.Pair;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * A password manager for tests that fills nothing. Android lists the requests it was sent
 * ({@link AutofillTest}). For a page with fields {@code id=u} and {@code id=p} it asks Android to
 * offer saving them. Its dump, which {@code dumpsys activity service} prints, says whether it was
 * handed those fields and gives the username the person agreed to save. Each is also written to
 * a file of its own, {@code files/described} and {@code files/saved}: Android 10 ends the test
 * app's process once a save is done, and {@code dumpsys} only reaches a service that runs.
 *
 * <p>It is Java: Android starts it in the test app's own process, which has no Kotlin library,
 * since that comes with the app under test.
 */
public class TestPasswordManager extends AutofillService {
    private static volatile String described;
    private static volatile String saved;

    @Override
    public void onFillRequest(FillRequest request, CancellationSignal cancellationSignal, FillCallback callback) {
        AssistStructure structure = last(request.getFillContexts()).getStructure();
        AssistStructure.ViewNode username = find(structure, "u");
        AssistStructure.ViewNode password = find(structure, "p");
        if (username != null && password != null) described = keep("described", "u,p");
        if (username == null || password == null) {
            callback.onSuccess(null);
            return;
        }
        SaveInfo save = new SaveInfo.Builder(
            SaveInfo.SAVE_DATA_TYPE_USERNAME | SaveInfo.SAVE_DATA_TYPE_PASSWORD,
            new AutofillId[] {username.getAutofillId(), password.getAutofillId()}
        ).build();
        callback.onSuccess(new FillResponse.Builder().setSaveInfo(save).build());
    }

    @Override
    public void onSaveRequest(SaveRequest request, SaveCallback callback) {
        AssistStructure.ViewNode username = find(last(request.getFillContexts()).getStructure(), "u");
        AutofillValue value = username == null ? null : username.getAutofillValue();
        saved = keep("saved", value == null ? "" : value.getTextValue().toString());
        callback.onSuccess();
    }

    @Override
    protected void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        if (args.length > 0 && "reset".equals(args[0])) {
            described = null;
            saved = null;
        }
        writer.println("fields=" + described);
        writer.println("saved=" + saved);
    }

    private String keep(String name, String text) {
        try (FileOutputStream out = openFileOutput(name, MODE_PRIVATE)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return text;
    }

    private static FillContext last(List<FillContext> contexts) {
        return contexts.get(contexts.size() - 1);
    }

    /** The field of a page whose {@code id} attribute is {@code id}. */
    private static AssistStructure.ViewNode find(AssistStructure structure, String id) {
        for (int i = 0; i < structure.getWindowNodeCount(); i++) {
            AssistStructure.ViewNode found = find(structure.getWindowNodeAt(i).getRootViewNode(), id);
            if (found != null) return found;
        }
        return null;
    }

    private static AssistStructure.ViewNode find(AssistStructure.ViewNode node, String id) {
        if (node.getHtmlInfo() != null && node.getHtmlInfo().getAttributes() != null) {
            for (Pair<String, String> attribute : node.getHtmlInfo().getAttributes()) {
                if ("id".equals(attribute.first) && id.equals(attribute.second)) return node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AssistStructure.ViewNode found = find(node.getChildAt(i), id);
            if (found != null) return found;
        }
        return null;
    }
}
