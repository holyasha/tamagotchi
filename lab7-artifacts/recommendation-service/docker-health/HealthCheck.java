import java.net.HttpURLConnection;
import java.net.URL;

public final class HealthCheck {
  public static void main(String[] args) throws Exception {
    if (args.length != 1) System.exit(2);
    HttpURLConnection c = (HttpURLConnection) new URL(args[0]).openConnection();
    c.setConnectTimeout(1500); c.setReadTimeout(1500); c.setRequestMethod("GET");
    int code = c.getResponseCode(); c.disconnect();
    if (code < 200 || code >= 300) System.exit(1);
  }
}
