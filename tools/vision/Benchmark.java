// SPDX-License-Identifier: Apache-2.0
import com.ribat.browser.*;
import com.ribat.core.VisionMode;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import javax.imageio.ImageIO;
import kotlin.Unit;

/** Run production Kotlin preprocessing and classifiers on desktop ONNX Runtime. */
class Benchmark {
    static int[] sample(BufferedImage src, int w, int h, Region face) {
        var target = new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        var g = target.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        int x=src.getWidth(), y=src.getHeight();
        if (face == null) g.drawImage(src,0,0,w,h,null);
        else g.drawImage(src,0,0,w,h,
            Math.max(0,Math.round((face.getX()-face.getWidth()/2)*x)),
            Math.max(0,Math.round((face.getY()-face.getHeight()/2)*y)),
            Math.min(x,Math.round((face.getX()+face.getWidth()/2)*x)),
            Math.min(y,Math.round((face.getY()+face.getHeight()/2)*y)),null);
        g.dispose();
        return target.getRGB(0,0,w,h,null,0,w);
    }

    public static void main(String[] args) throws Exception {
        var dir = new File(args[0]);
        var work = Files.createTempDirectory("vision-test").toFile();
        try {
            var pack = new VisionPack(work, name -> {
                try { return new FileInputStream("app/src/main/assets/"+name); }
                catch (IOException e) { throw new UncheckedIOException(e); }
            });
            if (!pack.prepare(false).equals("missing")) throw new AssertionError();
            for (var item: pack.getFiles()) {
                var dest = new File(work,item.getKey()+".weights");
                try (var input = new FileInputStream(new File(dir,dest.getName()))) { item.install(dest,input); }
            }
            if (!pack.prepare(false).equals("ready")) throw new AssertionError();
            try (var net = new VisionNetwork(work)) {
                for (String file: new String[]{"field.jpg","female.jpg","male.png","man.png","astronaut.png","person.jpg","portrait.jpg","500.jpg","cabanel.jpg","titian.jpg","olympia.jpg"}) {
                    var src = ImageIO.read(new File(dir,file));
                    String row = "";
                    for (var mode : new VisionMode[]{VisionMode.LENIENT,VisionMode.BALANCED,VisionMode.STRICT}) {
                        long start = System.nanoTime();
                        boolean pass = net.safe(mode,src.getWidth(),src.getHeight(),(w,h,box)->sample(src,w,h,box));
                        row += pass ? 'Y' : 'N';
                        System.out.printf("%s %s %s %.1f ms%n",file,mode,pass?"clear":"masked",(System.nanoTime()-start)/1e6);
                    }
                    System.out.println(file+" "+row);
                    boolean pass = switch(file) {
                        case "field.jpg" -> row.equals("YYY");
                        case "female.jpg", "astronaut.png" -> row.equals("NNN");
                        case "male.png", "man.png" -> row.equals("YYN");
                        case "person.jpg", "500.jpg", "cabanel.jpg", "titian.jpg" -> row.endsWith("N");
                        default -> true;
                    };
                    if (!pass) throw new AssertionError(file + " " + row);
                }
            }
            try (var out = new RandomAccessFile(new File(work,"safety.weights"),"rw")) {
                out.seek(512);
                int old = out.readUnsignedByte();
                out.seek(512);
                out.write(old^1);
            }
            if (!pack.prepare(false).equals("invalid")) throw new AssertionError();
            // A late failure must leave the three good files in place even on retry.
            PackTransport offline = url -> {
                if (!url.getHost().equals("huggingface.co")) throw new AssertionError("re-downloaded verified file");
                return new PackResponse(403, null, null, () -> Unit.INSTANCE);
            };
            try {
                pack.prepare(true, offline, null, failure -> Unit.INSTANCE);
                throw new AssertionError("HTTP failure accepted");
            } catch (Exception ex) {
                if (!(ex instanceof PackFailure failure) ||
                    !failure.getDetail().equals("safety:response · HTTP 403")) throw ex;
            }
            for (var item: pack.getFiles().subList(0,3)) {
                if (!item.verified(new File(work,item.getKey()+".weights"))) throw new AssertionError(item.getKey());
            }
            PackTransport retry = url -> {
                if (!url.getHost().equals("huggingface.co")) throw new AssertionError("unexpected retry");
                try {
                    return new PackResponse(200, null, new FileInputStream(new File(dir,"safety.weights")),
                        () -> Unit.INSTANCE);
                } catch (IOException ex) { throw new UncheckedIOException(ex); }
            };
            if (!pack.prepare(true, retry, null, failure -> Unit.INSTANCE).equals("ready")) throw new AssertionError();
            System.out.println("Missing, verified, offline, corrupt cache, late failure and selective retry passed");
        } finally {
            for (File file : work.listFiles()) Files.delete(file.toPath());
            Files.delete(work.toPath());
        }
    }
}
