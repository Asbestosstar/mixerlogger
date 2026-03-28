// File: com/asbestosstar/mixerlogger/MixerLoggerMain.java
package com.asbestosstar.mixerlogger;

import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.zip.*;

import com.google.gson.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public class MixerLoggerMain {

    public static boolean done = false;
    
    // Cached ASM version for performance
    private static final int ASM_VERSION = obtenerVersionMaximaASM();
    
    // GSON instance for refmap parsing
    private static final Gson gson = new GsonBuilder().create();

    /**
     * Obtiene la versión máxima de ASM compatible con el entorno actual. Verifica
     * desde ASM10 hacia ASM4 y devuelve la primera disponible.
     * 
     * @return Versión compatible de ASM
     */
    public static int obtenerVersionMaximaASM() {
        try {
            Class<?> clase = Opcodes.class;
            for (int i = 10; i >= 4; i--) {
                String nombreCampo = "ASM" + i;
                try {
                    Field campo = clase.getField(nombreCampo);
                    return campo.getInt(null);
                } catch (NoSuchFieldException e) {
                    // no existe, seguimos al siguiente menor
                }
            }
            return (4 << 16) | (0 << 8);
        } catch (Exception e) {
            throw new RuntimeException("Error al obtener la versión ASM", e);
        }
    }

    public static void doit() {
        if (!done) {
            System.out.println(
                    "MixerLogger! This should be removed in a production environment and only be used for testing crashes or else it may cause new ones!");
            String currentPath = System.getProperty("user.dir");
            File modsFolder = new File(currentPath + File.separator + "mods");
            File log = new File(currentPath + File.separator + "logs/MixerLogger.log");
            
            // ✅ Delete existing log file before creating a new one
            if (log.exists() && !log.delete()) {
                System.err.println("[WARN] Could not delete existing log file: " + log.getAbsolutePath());
            }
            
            // Ensure parent directory exists
            log.getParentFile().mkdirs();

            List<ClassInfo> mixinClasses = findMixerClasses(modsFolder);

            // ✅ Use FileWriter WITHOUT append mode (false = overwrite)
            try (PrintWriter printWriter = new PrintWriter(new FileWriter(log, false))) {
                for (ClassInfo classInfo : mixinClasses) {
                    // ✅ Instrument FIRST to populate reference lists
                    classInfo.instrument();
                    
                    // Load refmap data for this mixin (only used for @Inject/@Overwrite/@Shadow)
                    RefmapData refmapData = loadRefmapForClass(classInfo, modsFolder);
                    
                    // ✅ ORIGINAL FORMAT - Machine parsable Key: Value format
                    // Originating JAR moved to BOTTOM as requested
                    printLine("Class Name", classInfo.className, printWriter);
                    printLine("Targets", formatList(classInfo.targets), printWriter);
                    printLine("ClassRef", formatList(classInfo.refClasses), printWriter);
                    printLine("MethodRef", formatList(classInfo.methodRefs), printWriter);
                    printLine("FieldRef", formatList(classInfo.fieldRefs), printWriter);
                    
                    // ➕ NEW: Mixin-specific fields in SAME parsable format
                    printLine("Mixin Methods", formatMixinMethods(classInfo.mixinMethods, classInfo.className, refmapData), printWriter);
                    printLine("Mixin Fields", formatMixinFields(classInfo.mixinFields, classInfo.className, refmapData), printWriter);
                    printLine("Inject Targets", formatInjectTargets(classInfo.injectTargets, classInfo.className, refmapData), printWriter);
                    
                    // ✅ Originating JAR at the BOTTOM
                    printLine("Originating JAR", classInfo.jarFile, printWriter);
                    
                    System.out.println("--------------------");
                    printWriter.println("--------------------");
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        done = true;
    }
    
    /**
     * Imprime una línea en formato parsable: Key: Value
     */
    private static void printLine(String key, String value, PrintWriter printWriter) {
        String line = key + ": " + value;
        System.out.println(line);
        printWriter.println(line);
    }
    
    /**
     * Formatea una lista como [item1, item2, item3] para parsing fácil
     */
    private static String formatList(List<String> list) {
        if (list == null || list.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            // Escape commas and brackets in values for safe parsing
            sb.append(list.get(i).replace("\\", "\\\\").replace(",", "\\,"));
        }
        sb.append("]");
        return sb.toString();
    }
    
    /**
     * Formatea métodos de mixin con targets y refmap en formato parsable
     * Output: [methodName(descriptor){targets:[t1,t2]}{refmap:mappedName}, ...]
     */
    private static String formatMixinMethods(List<MixinMethodInfo> methods, String className, RefmapData refmap) {
        if (methods == null || methods.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < methods.size(); i++) {
            if (i > 0) sb.append(", ");
            MixinMethodInfo m = methods.get(i);
            sb.append(m.methodName).append(m.descriptor);
            if (!m.targets.isEmpty()) {
                sb.append("{targets:").append(formatList(m.targets)).append("}");
            }
            if (refmap != null) {
                String mapped = refmap.findMapping(className, m.methodName, m.descriptor, false);
                if (mapped != null) {
                    sb.append("{refmap:").append(escapeValue(mapped)).append("}");
                }
            }
        }
        sb.append("]");
        return sb.toString();
    }
    
    /**
     * Formatea campos de mixin con refmap en formato parsable
     * Output: [fieldName:descriptor{refmap:mappedName}, ...]
     */
    private static String formatMixinFields(List<MixinFieldInfo> fields, String className, RefmapData refmap) {
        if (fields == null || fields.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) sb.append(", ");
            MixinFieldInfo f = fields.get(i);
            sb.append(f.fieldName).append(":").append(f.descriptor);
            if (refmap != null) {
                String mapped = refmap.findMapping(className, f.fieldName, null, true);
                if (mapped != null) {
                    sb.append("{refmap:").append(escapeValue(mapped)).append("}");
                }
            }
        }
        sb.append("]");
        return sb.toString();
    }
    
    /**
     * Formatea targets de @Inject/@Overwrite con refmap en formato parsable
     * Output: [target1{refmap:mapped}, target2{refmap:mapped}, ...]
     */
    private static String formatInjectTargets(List<String> targets, String className, RefmapData refmap) {
        if (targets == null || targets.isEmpty()) return "[]";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0) sb.append(", ");
            String target = targets.get(i);
            sb.append(escapeValue(target));
            if (refmap != null) {
                String mapped = refmap.findTargetMapping(className, target);
                if (mapped != null) {
                    sb.append("{refmap:").append(escapeValue(mapped)).append("}");
                }
            }
        }
        sb.append("]");
        return sb.toString();
    }
    
    /**
     * Escapa caracteres especiales para parsing seguro
     */
    private static String escapeValue(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace(",", "\\,").replace("{", "\\{").replace("}", "\\}");
    }
    
    /**
     * Busca y carga el refmap asociado a una clase mixin desde los JARs en la carpeta de mods.
     * El refmap solo se usa para mapear targets de @Inject/@Overwrite y campos @Shadow.
     */
    private static RefmapData loadRefmapForClass(ClassInfo classInfo, File modsFolder) {
        String[] refmapPatterns = {
            "mixins.%s.refmap.json",
            "%s.refmap.json", 
            "mixin.%s.refmap.json",
            "refmap.json"
        };
        
        String modid = extractModidFromClassOrJar(classInfo.className, classInfo.jarFile);
        
        File[] jarFiles = modsFolder.listFiles((dir, name) -> name.endsWith(".jar"));
        if (jarFiles == null) return null;
        
        for (File jarFile : jarFiles) {
            try (ZipFile zipFile = new ZipFile(jarFile)) {
                Enumeration<? extends ZipEntry> entries = zipFile.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String entryName = entry.getName();
                    
                    if (entryName.endsWith(".refmap.json") || entryName.endsWith("refmap.json")) {
                        try (InputStream is = zipFile.getInputStream(entry)) {
                            RefmapData refmap = parseRefmap(is, entryName);
                            if (refmap != null && refmap.containsMixin(classInfo.className)) {
                                return refmap;
                            }
                        } catch (Exception e) {
                            // Continue searching
                        }
                    }
                    
                    if (modid != null && !modid.isEmpty()) {
                        for (String pattern : refmapPatterns) {
                            String expectedName = String.format(pattern, modid);
                            if (entryName.equals(expectedName) || entryName.endsWith("/" + expectedName)) {
                                try (InputStream is = zipFile.getInputStream(entry)) {
                                    RefmapData refmap = parseRefmap(is, entryName);
                                    if (refmap != null) return refmap;
                                } catch (Exception e) {
                                    // Continue
                                }
                                break;
                            }
                        }
                    }
                }
            } catch (IOException e) {
                // Continue with next JAR
            }
        }
        return null;
    }
    
    private static String extractModidFromClassOrJar(String className, String jarPath) {
        File jarFile = new File(jarPath);
        String jarName = jarFile.getName().replace(".jar", "");
        
        if (jarName.matches("^[a-z][a-z0-9_-]*(-.*)?$")) {
            int dashIndex = jarName.indexOf('-');
            return dashIndex > 0 ? jarName.substring(0, dashIndex) : jarName;
        }
        
        if (className != null && className.contains(".")) {
            String[] parts = className.split("\\.");
            if (parts.length >= 3 && parts[0].equals("net") && parts[1].equals("blay09")) {
                return parts.length > 3 ? parts[3] : parts[2];
            }
            if (parts.length >= 2) {
                return parts[1];
            }
        }
        return null;
    }
    
    private static RefmapData parseRefmap(InputStream inputStream, String sourceName) {
        try {
            JsonObject root = gson.fromJson(new InputStreamReader(inputStream, "UTF-8"), JsonObject.class);
            if (root == null || !root.has("mappings")) return null;
            
            RefmapData refmap = new RefmapData();
            JsonObject mappings = root.getAsJsonObject("mappings");
            
            for (Map.Entry<String, JsonElement> entry : mappings.entrySet()) {
                String mixinClass = entry.getKey();
                JsonObject classMappings = entry.getValue().getAsJsonObject();
                
                Map<String, String> methodMappings = new HashMap<>();
                Map<String, String> fieldMappings = new HashMap<>();
                
                for (Map.Entry<String, JsonElement> mappingEntry : classMappings.entrySet()) {
                    String key = mappingEntry.getKey();
                    String value = mappingEntry.getValue().getAsString();
                    // Methods have parentheses, fields don't
                    if (key.contains("(") && key.contains(")")) {
                        methodMappings.put(key, value);
                    } else {
                        fieldMappings.put(key, value);
                    }
                }
                refmap.addMixinMappings(mixinClass, methodMappings, fieldMappings);
            }
            return refmap;
        } catch (Exception e) {
            System.err.println("[WARN] Error parsing refmap from " + sourceName + ": " + e.getMessage());
            return null;
        }
    }
    
    public static List<ClassInfo> findMixerClasses(File folder) {
        List<ClassInfo> mixinClasses = new ArrayList<>();
        Set<String> visitedJars = new HashSet<>();
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    mixinClasses.addAll(findMixerClasses(file));
                } else if (file.getName().endsWith(".jar")) {
                    findMixerClassesInJar(file, mixinClasses, visitedJars);
                }
            }
        }
        return mixinClasses;
    }

    public static void findMixerClassesInJar(File jarFile, List<ClassInfo> mixinClasses, Set<String> visitedJars) {
        try (ZipFile zipFile = new ZipFile(jarFile)) {
            findMixerClassesInZipFile(zipFile, jarFile.getName(), mixinClasses, visitedJars);
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void findMixerClassesInZipFile(ZipFile zipFile, String jarPath, List<ClassInfo> mixinClasses,
            Set<String> visitedJars) {
        Enumeration<? extends ZipEntry> entries = zipFile.entries();
        while (entries.hasMoreElements()) {
            ZipEntry entry = entries.nextElement();
            String name = entry.getName();
            if (name.endsWith(".jar") && !visitedJars.contains(jarPath + "!" + name)) {
                visitedJars.add(jarPath + "!" + name);
                try (InputStream nestedJarStream = zipFile.getInputStream(entry)) {
                    findMixerClassesInNestedJar(nestedJarStream, mixinClasses, visitedJars, jarPath);
                } catch (IOException e) {
                    e.printStackTrace();
                }
            } else if (name.endsWith(".class")) {
                String className = name.replace('/', '.').substring(0, name.length() - 6);
                try (InputStream classStream = zipFile.getInputStream(entry)) {
                    byte[] classBytes = readFully(classStream);
                    if (isMixinClass(classBytes)) {
                        ClassInfo info = parseClassInfo(className, classBytes, jarPath);
                        if (info != null) {
                            info.setClassBytes(classBytes);
                            mixinClasses.add(info);
                        }
                    }
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
    }

    public static void findMixerClassesInNestedJar(InputStream nestedJarStream, List<ClassInfo> mixinClasses,
            Set<String> visitedJars, String originalJar) {
        try (ZipInputStream zis = new ZipInputStream(nestedJarStream)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.getName().endsWith(".class")) {
                    String className = entry.getName().replace('/', '.').substring(0, entry.getName().length() - 6);
                    byte[] classBytes = readFully(zis);
                    if (isMixinClass(classBytes)) {
                        ClassInfo info = parseClassInfo(className, classBytes, originalJar);
                        if (info != null) {
                            info.setClassBytes(classBytes);
                            mixinClasses.add(info);
                        }
                    }
                }
                zis.closeEntry();
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static byte[] readFully(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) != -1) {
            baos.write(buffer, 0, read);
        }
        return baos.toByteArray();
    }

    public static boolean isMixinClass(byte[] classBytes) {
        try {
            ClassReader cr = new ClassReader(classBytes);
            MixinDetectorVisitor detector = new MixinDetectorVisitor();
            cr.accept(detector, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return detector.foundMixin;
        } catch (Exception e) {
            return false;
        }
    }

    public static ClassInfo parseClassInfo(String className, byte[] classBytes, String jarPath) {
        try {
            ClassReader cr = new ClassReader(classBytes);
            ClassNode cn = new ClassNode(ASM_VERSION);
            cr.accept(cn, ClassReader.SKIP_FRAMES);

            ClassInfo info = new ClassInfo();
            info.className = cn.name.replace('/', '.');
            info.jarFile = jarPath;

            if (cn.superName != null && !cn.superName.equals("java/lang/Object")) {
                info.refClasses.add(cn.superName.replace('/', '.'));
            }
            if (cn.interfaces != null) {
                for (String iface : cn.interfaces) {
                    info.refClasses.add(iface.replace('/', '.'));
                }
            }

            extractMixinTargets(cn, info);
            extractMixinMembers(cn, info);

            return info;
        } catch (Exception e) {
            System.err.println("[ERROR] parseClassInfo failed for " + className + ": " + e.getMessage());
            e.printStackTrace();
            return null;
        }
    }

    private static void extractMixinTargets(ClassNode cn, ClassInfo info) {
        List<AnnotationNode>[] annotationLists = new List[] { cn.visibleAnnotations, cn.invisibleAnnotations };
        
        for (List<AnnotationNode> annotations : annotationLists) {
            if (annotations == null) continue;
            for (AnnotationNode ann : annotations) {
                if (ann.desc == null) continue;
                if (ann.desc.contains("org/spongepowered/asm/mixin/Mixin")) {
                    if (ann.values == null) continue;
                    for (int i = 0; i < ann.values.size(); i += 2) {
                        Object keyObj = ann.values.get(i);
                        Object value = ann.values.get(i + 1);
                        if (!(keyObj instanceof String)) continue;
                        String key = (String) keyObj;
                        if ("targets".equals(key) && value instanceof List) {
                            @SuppressWarnings("unchecked")
                            List<String> stringTargets = (List<String>) value;
                            for (String target : stringTargets) {
                                if (target != null && !info.targets.contains(target)) {
                                    info.targets.add(target);
                                }
                            }
                        } else if ("value".equals(key)) {
                            if (value instanceof org.objectweb.asm.Type) {
                                org.objectweb.asm.Type type = (org.objectweb.asm.Type) value;
                                if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                                    String targetClass = type.getClassName();
                                    if (targetClass != null && !info.targets.contains(targetClass)) {
                                        info.targets.add(targetClass);
                                    }
                                }
                            } else if (value instanceof List) {
                                @SuppressWarnings("unchecked")
                                List<Object> typeValues = (List<Object>) value;
                                for (Object tv : typeValues) {
                                    if (tv instanceof org.objectweb.asm.Type) {
                                        org.objectweb.asm.Type type = (org.objectweb.asm.Type) tv;
                                        if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                                            String targetClass = type.getClassName();
                                            if (targetClass != null && !info.targets.contains(targetClass)) {
                                                info.targets.add(targetClass);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    return;
                }
            }
        }
    }

    private static void extractMixinMembers(ClassNode cn, ClassInfo info) {
        if (cn.methods != null) {
            for (MethodNode method : cn.methods) {
                List<AnnotationNode> annotations = method.visibleAnnotations;
                if (annotations == null) continue;
                for (AnnotationNode ann : annotations) {
                    if (ann.desc == null) continue;
                    if (ann.desc.contains("org/spongepowered/asm/mixin/injection/Inject")) {
                        MixinMethodInfo mixinMethod = new MixinMethodInfo();
                        mixinMethod.methodName = method.name;
                        mixinMethod.descriptor = method.desc;
                        if (ann.values != null) {
                            for (int i = 0; i < ann.values.size(); i += 2) {
                                Object key = ann.values.get(i);
                                Object value = ann.values.get(i + 1);
                                if ("method".equals(key) && value instanceof List) {
                                    @SuppressWarnings("unchecked")
                                    List<String> targets = (List<String>) value;
                                    for (String target : targets) {
                                        if (target != null && !target.isEmpty()) {
                                            mixinMethod.targets.add(target);
                                            if (!info.injectTargets.contains(target)) {
                                                info.injectTargets.add(target);
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        info.mixinMethods.add(mixinMethod);
                    } else if (ann.desc.contains("org/spongepowered/asm/mixin/Overwrite")) {
                        MixinMethodInfo mixinMethod = new MixinMethodInfo();
                        mixinMethod.methodName = method.name;
                        mixinMethod.descriptor = method.desc;
                        String targetSig = method.name + method.desc;
                        if (!info.injectTargets.contains(targetSig)) {
                            info.injectTargets.add(targetSig);
                        }
                        info.mixinMethods.add(mixinMethod);
                    }
                }
            }
        }
        if (cn.fields != null) {
            for (FieldNode field : cn.fields) {
                if (field.visibleAnnotations != null) {
                    for (AnnotationNode ann : field.visibleAnnotations) {
                        if (ann.desc != null && ann.desc.contains("org/spongepowered/asm/mixin/Shadow")) {
                            MixinFieldInfo mixinField = new MixinFieldInfo();
                            mixinField.fieldName = field.name;
                            mixinField.descriptor = field.desc;
                            info.mixinFields.add(mixinField);
                            if (!info.injectTargets.contains(field.name)) {
                                info.injectTargets.add(field.name);
                            }
                            break;
                        }
                    }
                }
            }
        }
    }

    static class MixinDetectorVisitor extends ClassVisitor {
        boolean foundMixin = false;
        public MixinDetectorVisitor() { super(ASM_VERSION); }
        @Override
        public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(desc)) { foundMixin = true; }
            return null;
        }
    }

    public static class ClassInfo {
        public String className;
        public String jarFile;
        public List<String> targets = new ArrayList<>();
        public List<String> refClasses = new ArrayList<>();
        public List<String> methodRefs = new ArrayList<>();
        public List<String> fieldRefs = new ArrayList<>();
        
        // Mixin-specific members (only these use refmap)
        public List<MixinMethodInfo> mixinMethods = new ArrayList<>();
        public List<MixinFieldInfo> mixinFields = new ArrayList<>();
        public List<String> injectTargets = new ArrayList<>();
        
        private byte[] classBytes;
        public void setClassBytes(byte[] bytes) { this.classBytes = bytes; }

        public void instrument() {
            if (classBytes == null) return;
            try {
                ClassReader cr = new ClassReader(classBytes);
                ClassNode cn = new ClassNode(ASM_VERSION);
                cr.accept(cn, ClassReader.SKIP_FRAMES);
                ReferenceCollectorVisitor collector = new ReferenceCollectorVisitor(this);
                if (cn.methods != null) {
                    for (MethodNode method : cn.methods) {
                        if (method.instructions != null && method.instructions.size() > 0) {
                            method.accept(collector);
                        }
                    }
                }
                if (cn.fields != null) {
                    for (FieldNode field : cn.fields) {
                        if (field.desc != null) collector.addRefClassFromDescriptor(field.desc);
                        if (field.signature != null) collector.addRefClassFromSignature(field.signature);
                    }
                }
                if (cn.visibleAnnotations != null) {
                    for (AnnotationNode ann : cn.visibleAnnotations) {
                        if (ann.desc != null) collector.addRefClassFromDescriptor(ann.desc);
                    }
                }
                if (cn.methods != null) {
                    for (MethodNode method : cn.methods) {
                        if (method.visibleAnnotations != null) {
                            for (AnnotationNode ann : method.visibleAnnotations) {
                                if (ann.desc != null) collector.addRefClassFromDescriptor(ann.desc);
                            }
                        }
                    }
                }
            } catch (Exception e) { e.printStackTrace(); }
        }

        public String getName() { return className; }
        public List<String> getTargets() { return targets; }
        public List<String> getRefClasses() { return refClasses; }
        public List<String> getRefMethods() { return methodRefs; }
        public List<String> getRefFields() { return fieldRefs; }
        public String getJarFile() { return jarFile; }
    }

    public static class MixinMethodInfo {
        public String methodName;
        public String descriptor;
        public List<String> targets = new ArrayList<>();
    }
    
    public static class MixinFieldInfo {
        public String fieldName;
        public String descriptor;
    }

    static class ReferenceCollectorVisitor extends MethodVisitor {
        private final ClassInfo info;
        public ReferenceCollectorVisitor(ClassInfo info) { super(ASM_VERSION); this.info = info; }

        @Override public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean itf) {
            info.methodRefs.add(owner.replace('/', '.') + "." + name + descriptor); addRefClass(owner);
        }
        @Override public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            info.fieldRefs.add(owner.replace('/', '.') + "." + name + ":" + descriptor); addRefClass(owner);
        }
        @Override public void visitTypeInsn(int opcode, String type) { if (type != null) addRefClass(type); }
        @Override public void visitMultiANewArrayInsn(String descriptor, int dims) {
            String elementType = descriptor;
            while (elementType.startsWith("[")) elementType = elementType.substring(1);
            if (!elementType.isEmpty()) addRefClass(elementType);
        }
        @Override public void visitLdcInsn(Object value) {
            if (value instanceof org.objectweb.asm.Type) {
                org.objectweb.asm.Type type = (org.objectweb.asm.Type) value;
                if (type.getSort() == org.objectweb.asm.Type.OBJECT || type.getSort() == org.objectweb.asm.Type.ARRAY) {
                    String internalName = type.getInternalName();
                    if (internalName != null) addRefClass(internalName);
                }
            }
        }
        @Override public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
            addRefClassFromDescriptor(descriptor);
            for (Object arg : bootstrapMethodArguments) {
                if (arg instanceof org.objectweb.asm.Type) {
                    org.objectweb.asm.Type type = (org.objectweb.asm.Type) arg;
                    if (type.getSort() == org.objectweb.asm.Type.OBJECT) addRefClass(type.getInternalName());
                }
            }
        }
        @Override public void visitLocalVariable(String name, String descriptor, String signature, Label start, Label end, int index) {
            if (signature != null) addRefClassFromSignature(signature);
            else if (descriptor != null) addRefClassFromDescriptor(descriptor);
        }
        @Override public AnnotationVisitor visitAnnotationDefault() { return new AnnotationRefCollector(info, null); }
        @Override public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            addRefClassFromDescriptor(descriptor); return new AnnotationRefCollector(info, descriptor);
        }
        @Override public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            addRefClassFromDescriptor(descriptor); return new AnnotationRefCollector(info, descriptor);
        }
        @Override public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
            if (type != null) addRefClass(type);
        }
        @Override public AnnotationVisitor visitLocalVariableAnnotation(int typeRef, TypePath typePath, Label[] start, Label[] end, int[] index, String descriptor, boolean visible) {
            addRefClassFromDescriptor(descriptor); return new AnnotationRefCollector(info, descriptor);
        }
        @Override public AnnotationVisitor visitInsnAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
            addRefClassFromDescriptor(descriptor); return new AnnotationRefCollector(info, descriptor);
        }
        @Override public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
            addRefClassFromDescriptor(descriptor); return new AnnotationRefCollector(info, descriptor);
        }

        private void addRefClass(String input) {
            if (input == null || input.isEmpty()) return;
            String name = input.trim();
            while (name.startsWith("[")) name = name.substring(1);
            if (name.startsWith("L") && name.endsWith(";") && name.length() > 2) name = name.substring(1, name.length() - 1);
            if (name.length() == 1 && "ZBCSIJFDV".indexOf(name.charAt(0)) >= 0) return;
            if (!name.contains("/") && !name.contains(".")) return;
            String className = name.replace('/', '.');
            if (!info.refClasses.contains(className)) info.refClasses.add(className);
        }

        private void addRefClassFromDescriptor(String descriptor) {
            if (descriptor == null || descriptor.isEmpty()) return;
            try {
                org.objectweb.asm.Type type = org.objectweb.asm.Type.getType(descriptor);
                addRefClassFromType(type);
            } catch (Exception e) {
                int pos = 0;
                while (pos < descriptor.length()) {
                    int start = descriptor.indexOf('L', pos); if (start < 0) break;
                    int end = descriptor.indexOf(';', start); if (end < 0) break;
                    String internal = descriptor.substring(start + 1, end);
                    addRefClass(internal); pos = end + 1;
                }
            }
        }

        private void addRefClassFromType(org.objectweb.asm.Type type) {
            if (type == null) return;
            switch (type.getSort()) {
                case org.objectweb.asm.Type.OBJECT: addRefClass(type.getInternalName()); break;
                case org.objectweb.asm.Type.ARRAY:
                    org.objectweb.asm.Type elementType = type.getElementType();
                    if (elementType.getSort() == org.objectweb.asm.Type.OBJECT) addRefClass(elementType.getInternalName());
                    break;
                case org.objectweb.asm.Type.METHOD:
                    for (org.objectweb.asm.Type argType : type.getArgumentTypes()) addRefClassFromType(argType);
                    addRefClassFromType(type.getReturnType()); break;
            }
        }

        private void addRefClassFromSignature(String signature) {
            if (signature == null || signature.isEmpty()) return;
            int pos = 0;
            while (pos < signature.length()) {
                int start = signature.indexOf('L', pos); if (start < 0) break;
                int end = signature.indexOf(';', start); if (end < 0) break;
                String internal = signature.substring(start + 1, end);
                if (internal.length() != 1 || !"ABCDEFGHIJKLMNOPQRSTUVWXYZ".contains(internal)) addRefClass(internal);
                pos = end + 1;
            }
        }
    }

    static class AnnotationRefCollector extends AnnotationVisitor {
        private final ClassInfo info;
        @SuppressWarnings("unused") private final String annotationDesc;
        public AnnotationRefCollector(ClassInfo info, String annotationDesc) {
            super(ASM_VERSION); this.info = info; this.annotationDesc = annotationDesc;
        }
        @Override public void visit(String name, Object value) {
            if (value instanceof org.objectweb.asm.Type) {
                org.objectweb.asm.Type type = (org.objectweb.asm.Type) value;
                if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                    String className = type.getClassName();
                    if (!info.refClasses.contains(className)) info.refClasses.add(className);
                }
            }
        }
        @Override public void visitEnum(String name, String descriptor, String value) { addRefFromDesc(descriptor); }
        @Override public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            addRefFromDesc(descriptor); return new AnnotationRefCollector(info, descriptor);
        }
        @Override public AnnotationVisitor visitArray(String name) { return new AnnotationRefCollector(info, annotationDesc); }
        private void addRefFromDesc(String descriptor) {
            if (descriptor != null && descriptor.startsWith("L")) {
                int end = descriptor.indexOf(';'); if (end > 0) {
                    String internal = descriptor.substring(1, end);
                    String className = internal.replace('/', '.');
                    if (!info.refClasses.contains(className)) info.refClasses.add(className);
                }
            }
        }
    }

    /**
     * Clase para almacenar y consultar datos de un refmap de SpongePowered Mixin.
     * SOLO se usa para mapear targets de @Inject/@Overwrite y campos @Shadow.
     */
    public static class RefmapData {
        private final Map<String, Map<String, String>> methodMappings = new HashMap<>();
        private final Map<String, Map<String, String>> fieldMappings = new HashMap<>();
        
        public void addMixinMappings(String mixinClassName, Map<String, String> methods, Map<String, String> fields) {
            String normalizedClass = mixinClassName.replace('/', '.');
            if (!methods.isEmpty()) methodMappings.put(normalizedClass, new HashMap<>(methods));
            if (!fields.isEmpty()) fieldMappings.put(normalizedClass, new HashMap<>(fields));
        }
        
        public boolean containsMixin(String className) {
            String normalized = className.replace('/', '.');
            return methodMappings.containsKey(normalized) || fieldMappings.containsKey(normalized);
        }
        
        public String findMapping(String mixinClassName, String memberName, String descriptor, boolean isField) {
            String normalizedClass = mixinClassName.replace('/', '.');
            Map<String, String> mappings = isField ? fieldMappings.get(normalizedClass) : methodMappings.get(normalizedClass);
            if (mappings == null) return null;
            String lookupKey = isField ? memberName : memberName + descriptor;
            if (mappings.containsKey(lookupKey)) return mappings.get(lookupKey);
            if (isField && mappings.containsKey(memberName)) return mappings.get(memberName);
            return null;
        }
        
        public String findTargetMapping(String mixinClassName, String targetString) {
            String normalizedClass = mixinClassName.replace('/', '.');
            if (methodMappings.containsKey(normalizedClass)) {
                Map<String, String> mappings = methodMappings.get(normalizedClass);
                if (mappings.containsKey(targetString)) return mappings.get(targetString);
                for (Map.Entry<String, String> entry : mappings.entrySet()) {
                    String key = entry.getKey();
                    if (targetString.contains("(")) {
                        if (key.equals(targetString)) return entry.getValue();
                    } else {
                        int parenIdx = key.indexOf('(');
                        if (parenIdx > 0 && key.substring(0, parenIdx).equals(targetString)) return entry.getValue();
                    }
                }
            }
            if (fieldMappings.containsKey(normalizedClass)) {
                Map<String, String> mappings = fieldMappings.get(normalizedClass);
                if (mappings.containsKey(targetString)) return mappings.get(targetString);
            }
            return null;
        }
    }
}