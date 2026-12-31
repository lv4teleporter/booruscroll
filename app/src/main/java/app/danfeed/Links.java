package app.danfeed;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;
import app.danfeed.data.Site;

public final class Links {
    /** The sites whose pages open inside the app. */
    public static boolean isBooru(Uri uri) { return name(uri) != null; }
    static String name(Uri uri) { Site site = site(uri); return site == null ? null : site.getTitle(); }
    static Site site(Uri uri) {
        for (Site site : Site.getEntries()) {
            Uri base = Uri.parse(site.getBase());
            if (base.getScheme().equals(uri.getScheme()) && base.getAuthority().equals(uri.getAuthority())) return site;
        }
        return null;
    }

    /** Hands a link to the phone, so X and Pixiv links open in their own apps. */
    public static void openOutside(Activity from, Uri uri) {
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) return;
        try {
            from.startActivity(new Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(from, "No app can open this link", Toast.LENGTH_SHORT).show();
        }
    }

    private Links() {}
}
