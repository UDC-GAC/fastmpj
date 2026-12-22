package es.udc.gac.fastmpj.it;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import es.udc.gac.fastmpj.it.harness.FastMpjHome;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The README of the repository is also the README of the distribution, so every file that the Markdown documents point to must
 * travel in it, or the links are broken for whoever reads them from the extracted archive.
 */
class DistributionFilesIT
{
    private static final Pattern LINK = Pattern.compile("\\]\\(([^)#\\s]+)(?:#[^)]*)?\\)");

    @TempDir
    Path tmp;

    private Path home;

    @BeforeEach
    void extract()
    {
        home = FastMpjHome.extract(tmp).path();
    }

    private List<Path> markdownFiles() throws IOException
    {
        try (Stream<Path> files = Files.walk(home))
        {
            return files.filter(p -> p.getFileName().toString().endsWith(".md")).collect(Collectors.toList());
        }
    }

    @Test
    void everyRelativeLinkOfTheMarkdownFilesPointsToAFileOfTheDistribution() throws IOException
    {
        List<String> broken = new ArrayList<>();
        List<Path> documents = markdownFiles();

        assertTrue(documents.size() > 5, "the documents were not found in " + home);
        for (Path document : documents)
        {
            Matcher matcher = LINK.matcher(new String(Files.readAllBytes(document), java.nio.charset.StandardCharsets.UTF_8));

            while (matcher.find())
            {
                String target = matcher.group(1);

                if (target.contains(":") || target.startsWith("/"))
                    continue; // absolute URL (https:, mailto:) or not a file of the archive
                if (!Files.exists(document.getParent().resolve(target).normalize()))
                    broken.add(home.relativize(document) + " -> " + target);
            }
        }
        assertEquals(new ArrayList<String>(), broken, "links to files that are not in the distribution");
    }

    @Test
    void theFilesOfTheProjectCommunityAreInTheDistribution()
    {
        for (String name : new String[] { "LICENSE", "README.md", "CHANGELOG.md", "THIRD_PARTY.md", "CONTRIBUTING.md",
                "CODE_OF_CONDUCT.md", "SECURITY.md", "CITATION.cff" })
            assertTrue(Files.isRegularFile(home.resolve(name)), name + " is not in the distribution");
    }
}
