package com.esci.rewrite.index;

import com.esci.rewrite.model.ProductDoc;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.StringField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.index.DirectoryReader;
import org.apache.lucene.index.IndexWriter;
import org.apache.lucene.index.IndexWriterConfig;
import org.apache.lucene.queryparser.classic.MultiFieldQueryParser;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.queryparser.classic.QueryParser;
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.ScoreDoc;
import org.apache.lucene.search.TopDocs;
import org.apache.lucene.search.similarities.BM25Similarity;
import org.apache.lucene.store.ByteBuffersDirectory;
import org.apache.lucene.store.Directory;

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * In-memory BM25 index backed by Apache Lucene.
 *
 * <p>Fields are boosted so that a match in the title outweighs the description,
 * and a brand match outweighs free text.
 */
public final class Bm25Index implements Closeable {

    public record ScoredDoc(String productId, float score) {
    }

    private final String locale;
    private final Analyzer analyzer;
    private final Directory directory;
    private final IndexWriter writer;
    private DirectoryReader reader;
    private IndexSearcher searcher;

    public Bm25Index(String locale) throws IOException {
        this.locale = locale;
        this.analyzer = LocaleAnalyzers.forLocale(locale);
        this.directory = new ByteBuffersDirectory();
        IndexWriterConfig config = new IndexWriterConfig(analyzer);
        config.setSimilarity(new BM25Similarity(1.2f, 0.75f));
        config.setOpenMode(IndexWriterConfig.OpenMode.CREATE);
        this.writer = new IndexWriter(directory, config);
    }

    public void add(ProductDoc product) throws IOException {
        Document document = new Document();
        document.add(new StringField("product_id", product.productId(), Field.Store.YES));
        document.add(new TextField("title", product.title(), Field.Store.NO));
        document.add(new TextField("description", product.description(), Field.Store.NO));
        document.add(new TextField("brand", product.brand(), Field.Store.NO));
        document.add(new StringField("locale", product.locale(), Field.Store.YES));
        writer.addDocument(document);
    }

    public void addAll(Iterable<ProductDoc> products) throws IOException {
        for (ProductDoc product : products) {
            add(product);
        }
    }

    public void commit() throws IOException {
        writer.commit();
        if (reader != null) {
            reader.close();
        }
        reader = DirectoryReader.open(writer);
        searcher = new IndexSearcher(reader);
        searcher.setSimilarity(new BM25Similarity(1.2f, 0.75f));
    }

    public List<ScoredDoc> search(String query, int topK) throws IOException, ParseException {
        if (searcher == null) {
            throw new IllegalStateException("commit() must be called before search()");
        }
        if (query == null || query.isBlank()) {
            return List.of();
        }
        MultiFieldQueryParser parser = new MultiFieldQueryParser(
                new String[]{"title", "description", "brand"},
                analyzer,
                Map.of("title", 3.0f, "brand", 2.0f, "description", 1.0f)
        );
        Query parsed = parser.parse(QueryParser.escape(query));
        TopDocs topDocs = searcher.search(parsed, topK);
        List<ScoredDoc> results = new ArrayList<>(topDocs.scoreDocs.length);
        for (ScoreDoc scoreDoc : topDocs.scoreDocs) {
            Document stored = searcher.storedFields().document(scoreDoc.doc);
            results.add(new ScoredDoc(stored.get("product_id"), scoreDoc.score));
        }
        return results;
    }

    public int size() {
        return reader == null ? 0 : reader.numDocs();
    }

    public String locale() {
        return locale;
    }

    @Override
    public void close() throws IOException {
        if (reader != null) {
            reader.close();
        }
        writer.close();
        directory.close();
        analyzer.close();
    }
}
