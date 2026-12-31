package app.jrny.browser.autofill;

import android.app.assist.AssistStructure;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.service.autofill.Dataset;
import android.service.autofill.AutofillService;
import android.service.autofill.FillCallback;
import android.service.autofill.FillContext;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveInfo;
import android.service.autofill.SaveRequest;
import android.util.Pair;
import android.view.View;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A password manager for tests that fills nothing. Android lists the requests it was sent
 * ({@link AutofillTest}). For a page with fields {@code id=u} and {@code id=p} it asks Android to
 * offer saving them. Its dump, which {@code dumpsys activity service} prints, says whether it was
 * handed those fields and gives the username the person agreed to save. Each is also written to
 * a file of its own, {@code files/described} and {@code files/saved}: Android 10 ends the test
 * app's process once a save is done, and {@code dumpsys} only reaches a service that runs. For a
 * field outside a page that Autofill knows as a username, it keeps the site the field names, in
 * {@code files/signin}. What it was handed lives as long as the service: the test app's process
 * outlives it, and a reset sent while it isn't bound reaches nothing, so each test starts with
 * one that knows nothing.
 *
 * <p>For a field of a page that names what it holds (its {@code autocomplete} attribute) it keeps
 * each such field with its Autofill hint, in {@code files/checkout}, and offers one dataset,
 * "Test address", that fills an address, a phone number, a card and a one-time code.
 *
 * <p>Any text it is handed from outside a page, so from Okapi's own screen, it adds to
 * {@code files/own}, a line each. While a file {@code files/slow} exists, it answers a request
 * it has nothing for only after {@link #SLOW_MS}, as one that is still starting does.
 *
 * <p>It is Java: Android starts it in the test app's own process, which has no Kotlin library,
 * since that comes with the app under test.
 */
public class TestPasswordManager extends AutofillService {
    static final long SLOW_MS = 4_000;

    private volatile String described;
    private volatile String saved;
    private volatile String signIn;

    @Override
    public void onFillRequest(FillRequest request, CancellationSignal cancellationSignal, FillCallback callback) {
        AssistStructure structure = last(request.getFillContexts()).getStructure();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) keepOwnText(structure.getWindowNodeAt(i).getRootViewNode());
        AssistStructure.ViewNode username = find(structure, "u");
        AssistStructure.ViewNode password = find(structure, "p");
        if (username != null && password != null) {
            described = keep("described", "u,p");
            // What the username field held when Android asked, as the page gave it.
            AutofillValue held = username.getAutofillValue();
            keep("held", held == null || !held.isText() ? "" : held.getTextValue().toString());
        }
        // A sign-in field outside a page, such as the HTTP sign-in dialog's, names its site.
        AssistStructure.ViewNode hinted = findHint(structure, View.AUTOFILL_HINT_USERNAME);
        if (hinted != null) signIn = keep("signin", String.valueOf(hinted.getWebDomain()));
        List<AssistStructure.ViewNode> checkout = new ArrayList<>();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) withAutocomplete(structure.getWindowNodeAt(i).getRootViewNode(), checkout);
        if (!checkout.isEmpty()) {
            StringBuilder fields = new StringBuilder();
            Dataset.Builder dataset = new Dataset.Builder(presentation("Test address"));
            boolean any = false;
            for (AssistStructure.ViewNode node : checkout) {
                String[] hints = node.getAutofillHints();
                String hint = hints == null || hints.length == 0 ? "" : hints[0];
                if (fields.length() > 0) fields.append(',');
                fields.append(attribute(node, "autocomplete")).append('=').append(hint).append('@').append(node.getWebDomain());
                AutofillValue value = valueFor(node, hint);
                if (value != null) {
                    dataset.setValue(node.getAutofillId(), value);
                    any = true;
                }
            }
            keep("checkout", fields.toString());
            if (username == null || password == null) {
                callback.onSuccess(any ? new FillResponse.Builder().addDataset(dataset.build()).build() : null);
                return;
            }
        }
        if (username == null || password == null) {
            if (new File(getFilesDir(), "slow").exists()) {
                new Handler(Looper.getMainLooper()).postDelayed(() -> callback.onSuccess(null), SLOW_MS);
            } else {
                callback.onSuccess(null);
            }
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
        AssistStructure structure = last(request.getFillContexts()).getStructure();
        for (int i = 0; i < structure.getWindowNodeCount(); i++) keepOwnText(structure.getWindowNodeAt(i).getRootViewNode());
        AssistStructure.ViewNode username = find(structure, "u");
        AutofillValue value = username == null ? null : username.getAutofillValue();
        saved = keep("saved", value == null ? "" : value.getTextValue().toString());
        callback.onSuccess();
    }

    @Override
    protected void dump(FileDescriptor fd, PrintWriter writer, String[] args) {
        if (args.length > 0 && "reset".equals(args[0])) {
            described = null;
            saved = null;
            signIn = null;
        }
        writer.println("fields=" + described);
        writer.println("saved=" + saved);
        writer.println("signin=" + signIn);
    }

    private RemoteViews presentation(String text) {
        RemoteViews views = new RemoteViews(getPackageName(), android.R.layout.simple_list_item_1);
        views.setTextViewText(android.R.id.text1, text);
        return views;
    }

    /** What "Test address" puts in a field with Android's hint {@code hint}. */
    private static AutofillValue valueFor(AssistStructure.ViewNode node, String hint) {
        switch (hint) {
            case "personName": return AutofillValue.forText("Ada Lovelace");
            case "emailAddress": return AutofillValue.forText("ada@example.com");
            case "phoneNumber": return AutofillValue.forText("+44 20 7946 0000");
            case "streetAddress": return AutofillValue.forText("12 Analytical Row");
            case "postalCode": return AutofillValue.forText("NW1 6XE");
            case "addressLocality": return AutofillValue.forText("London");
            case "creditCardSecurityCode": return AutofillValue.forText("737");
            case "creditCardNumber": return AutofillValue.forText("4111111111111111");
            case "creditCardExpirationDate": return AutofillValue.forText("12/30");
            case "smsOTPCode": return AutofillValue.forText("123456");
            case "addressCountry": {
                CharSequence[] options = node.getAutofillOptions();
                if (options == null) return AutofillValue.forText("United Kingdom");
                for (int i = 0; i < options.length; i++) if ("United Kingdom".contentEquals(options[i])) return AutofillValue.forList(i);
                return null;
            }
            default: return null;
        }
    }

    private static String attribute(AssistStructure.ViewNode node, String name) {
        if (node.getHtmlInfo() == null || node.getHtmlInfo().getAttributes() == null) return null;
        for (Pair<String, String> attribute : node.getHtmlInfo().getAttributes()) {
            if (name.equals(attribute.first)) return attribute.second;
        }
        return null;
    }

    /** The fields of a page under {@code node} whose autocomplete attribute names what they hold, a sign-in's aside. */
    private static void withAutocomplete(AssistStructure.ViewNode node, List<AssistStructure.ViewNode> into) {
        String autocomplete = attribute(node, "autocomplete");
        if (autocomplete != null && !autocomplete.equals("username") && !autocomplete.equals("current-password")) into.add(node);
        for (int i = 0; i < node.getChildCount(); i++) withAutocomplete(node.getChildAt(i), into);
    }

    /** Adds the text of each view under {@code node} that is no field of a page to {@code files/own}. */
    private void keepOwnText(AssistStructure.ViewNode node) {
        if (node.getHtmlInfo() == null && node.getWebDomain() == null) {
            AutofillValue value = node.getAutofillValue();
            CharSequence text = value != null && value.isText() ? value.getTextValue() : node.getText();
            if (text != null && text.length() > 0) {
                try (FileOutputStream out = openFileOutput("own", MODE_PRIVATE | MODE_APPEND)) {
                    out.write((text + "\n").getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) keepOwnText(node.getChildAt(i));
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

    /** The view whose Autofill hints include {@code hint}. */
    private static AssistStructure.ViewNode findHint(AssistStructure structure, String hint) {
        for (int i = 0; i < structure.getWindowNodeCount(); i++) {
            AssistStructure.ViewNode found = findHint(structure.getWindowNodeAt(i).getRootViewNode(), hint);
            if (found != null) return found;
        }
        return null;
    }

    private static AssistStructure.ViewNode findHint(AssistStructure.ViewNode node, String hint) {
        String[] hints = node.getAutofillHints();
        if (hints != null) {
            for (String each : hints) {
                if (hint.equals(each)) return node;
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AssistStructure.ViewNode found = findHint(node.getChildAt(i), hint);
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
