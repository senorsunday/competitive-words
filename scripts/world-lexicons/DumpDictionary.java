import java.io.PrintWriter;
import java.nio.file.Paths;
import morfologik.stemming.Dictionary;
import morfologik.stemming.DictionaryLookup;
import morfologik.stemming.WordData;

/** Writes every entry of a Morfologik dictionary as "form, lemma, tags" lines. Used by build-world-lexicons.py. */
public class DumpDictionary {
    public static void main(String[] args) throws Exception {
        try (PrintWriter out = new PrintWriter(args[1], "UTF-8")) {
            for (WordData entry : new DictionaryLookup(Dictionary.read(Paths.get(args[0])))) {
                out.println(entry.getWord() + "\t" + entry.getStem() + "\t" + entry.getTag());
            }
        }
    }
}
