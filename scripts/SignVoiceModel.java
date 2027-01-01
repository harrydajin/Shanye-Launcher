import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Creates a detached release descriptor. Run from the repository root on trusted model inputs only. */
class SignVoiceModel {
    static final List<String> SHERPA = List.of("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx", "tokens.txt");
    static final List<String> VOSK = List.of("README", "am/final.mdl", "conf/mfcc.conf", "conf/model.conf",
        "graph/disambig_tid.int", "graph/Gr.fst", "graph/HCLr.fst", "graph/phones/word_boundary.int",
        "ivector/final.dubm", "ivector/final.ie", "ivector/final.mat", "ivector/global_cmvn.stats",
        "ivector/online_cmvn.conf", "ivector/splice.conf");

    public static void main(String[] args) throws Exception {
        if (args.length != 4 || !Set.of("sherpa", "vosk").contains(args[0]))
            throw new IllegalArgumentException("Usage: java scripts/SignVoiceModel.java sherpa|vosk REVISION model.zip OUTPUT_DIR");
        String kind = args[0];
        int revision = Integer.parseInt(args[1]);
        Path input = Path.of(args[2]), output = Path.of(args[3]);
        boolean primary = kind.equals("sherpa");
        long limit = (primary ? 256L : 120L) << 20;
        long size = Files.size(input);
        if (revision < 1 || size < 1 || size > limit) throw new IOException("Invalid size or revision");
        String root = primary ? "sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30/" : "vosk-model-small-cn-0.22/";
        var required = new TreeSet<>(primary ? SHERPA : VOSK);
        var lengths = new TreeMap<String,Long>();
        try (ZipFile z = new ZipFile(input.toFile())) {
            if (z.size() > 128) throw new IOException("Too many files");
            long total = 0;
            for (var it = z.entries(); it.hasMoreElements();) {
                ZipEntry e = it.nextElement();
                if (!e.getName().startsWith(root)) throw new IOException("Unexpected model directory");
                String path = e.getName().substring(root.length());
                if (e.isDirectory() && required.stream().anyMatch(n -> n.startsWith(path))) continue;
                if (!required.contains(path) || lengths.put(path,e.getSize()) != null || e.getSize() < 0 ||
                    (e.getSize() == 0 && !path.equals("ivector/online_cmvn.conf")) ||
                    (!primary && e.getSize() > (64L << 20)) || (total += e.getSize()) > limit)
                    throw new IOException("Invalid model file: " + path);
                try (var stream = z.getInputStream(e)) {
                    if (stream.transferTo(OutputStream.nullOutputStream()) != e.getSize())
                        throw new IOException("Truncated model file");
                }
            }
        }
        if (!required.equals(lengths.keySet())) throw new IOException("Missing model files");
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = new DigestInputStream(Files.newInputStream(input),digest)) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
        var props = new Properties();
        try (var in = Files.newInputStream(Path.of(Objects.requireNonNull(System.getenv("CARCC_SIGNING_PROPERTIES"))))) {
            props.load(in);
        }
        var ks = KeyStore.getInstance(new File(props.getProperty("storeFile")), props.getProperty("storePassword").toCharArray());
        var privateKey = (PrivateKey)ks.getKey(props.getProperty("keyAlias"),props.getProperty("keyPassword").toCharArray());
        var signed = Signature.getInstance(switch(privateKey.getAlgorithm()) {
            case "RSA" -> "SHA256withRSA";
            case "EC" -> "SHA256withECDSA";
            default -> throw new IOException("Unsupported signing key");
        });
        String payload = String.join("|","shanye-asr-v1",kind,Integer.toString(revision),Long.toString(size),
            HexFormat.of().formatHex(digest.digest()),String.join(",",lengths.values().stream().map(String::valueOf).toList()));
        signed.initSign(privateKey);
        signed.update(payload.getBytes(StandardCharsets.UTF_8));
        var descriptor = payload + "\n" + Base64.getEncoder().encodeToString(signed.sign()) + "\n";
        Files.createDirectories(output);
        var tag = "model-" + kind + "-r" + revision;
        Files.copy(input, output.resolve(tag + ".zip"));
        Files.writeString(output.resolve(kind + ".txt"),descriptor,StandardOpenOption.CREATE_NEW);
        System.out.println("Verified and signed " + tag + " (" + size + " bytes). No uploads performed.");
    }
}
