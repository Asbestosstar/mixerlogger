// File: com/asbestosstar/mixerlogger/MixerLoggerMain.java
package com.asbestosstar.mixerlogger;

import java.io.*;
import java.lang.reflect.Field;
import java.util.*;
import java.util.zip.*;

import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

public class MixerLoggerMain {

    public static boolean done = false;
    
    // Cached ASM version for performance
    private static final int ASM_VERSION = obtenerVersionMaximaASM();

    /**
     * Obtiene la versión máxima de ASM compatible con el entorno actual. Verifica
     * desde ASM10 hacia ASM4 y devuelve la primera disponible.
     * 
     * @return Versión compatible de ASM
     */
    public static int obtenerVersionMaximaASM() {
        try {
            Class<?> clase = Opcodes.class;

            // Recorremos de mayor a menor (10 → 4)
            for (int i = 10; i >= 4; i--) {
                String nombreCampo = "ASM" + i;
                try {
                    Field campo = clase.getField(nombreCampo);
                    return campo.getInt(null);
                } catch (NoSuchFieldException e) {
                    // no existe, seguimos al siguiente menor
                }
            }

            // Si no se encontró ninguno, devolvemos ASM4 por defecto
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
                    
                    // ✅ Now read the populated values
                    String className = "Class Name: " + classInfo.className;
                    String targets = "Targets: " + classInfo.targets;
                    String classRef = "ClassRef: " + classInfo.refClasses;
                    String methodRef = "MethodRef: " + classInfo.methodRefs;
                    String fieldRef = "FieldRef: " + classInfo.fieldRefs;
                    String originatingJar = "Originating JAR: " + classInfo.jarFile;

                    System.out.println(className);
                    System.out.println(targets);
                    System.out.println(classRef);
                    System.out.println(methodRef);
                    System.out.println(fieldRef);
                    System.out.println(originatingJar);
                    System.out.println("--------------------");

                    printWriter.println(className);
                    printWriter.println(targets);
                    printWriter.println(classRef);
                    printWriter.println(methodRef);
                    printWriter.println(fieldRef);
                    printWriter.println(originatingJar);
                    printWriter.println("--------------------");
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
        done = true;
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

    // Java 8 compatible replacement for InputStream.readAllBytes()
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

        // Collect referenced classes from signature
        if (cn.superName != null && !cn.superName.equals("java/lang/Object")) {
            info.refClasses.add(cn.superName.replace('/', '.'));
        }
        if (cn.interfaces != null) {
            for (String iface : cn.interfaces) {
                info.refClasses.add(iface.replace('/', '.'));
            }
        }

        // ========== DEBUG: Print ALL annotations on the class ==========
        System.err.println("[DEBUG] === Annotations for " + info.className + " ===");
        
        // Check visibleAnnotations
        if (cn.visibleAnnotations != null && !cn.visibleAnnotations.isEmpty()) {
            System.err.println("[DEBUG] visibleAnnotations count: " + cn.visibleAnnotations.size());
            for (AnnotationNode ann : cn.visibleAnnotations) {
                System.err.println("[DEBUG]   visible: " + ann.desc + " | values: " + 
                    (ann.values != null ? ann.values.size() : 0) + " pairs");
                if (ann.values != null) {
                    for (int i = 0; i < ann.values.size(); i += 2) {
                        Object k = ann.values.get(i);
                        Object v = ann.values.get(i + 1);
                        System.err.println("[DEBUG]     " + k + " = " + v + 
                            " (type: " + (v != null ? v.getClass().getSimpleName() : "null") + ")");
                    }
                }
            }
        } else {
            System.err.println("[DEBUG] visibleAnnotations: null or empty");
        }
        
        // Check invisibleAnnotations (just in case)
        if (cn.invisibleAnnotations != null && !cn.invisibleAnnotations.isEmpty()) {
            System.err.println("[DEBUG] invisibleAnnotations count: " + cn.invisibleAnnotations.size());
            for (AnnotationNode ann : cn.invisibleAnnotations) {
                System.err.println("[DEBUG]   invisible: " + ann.desc + " | values: " + 
                    (ann.values != null ? ann.values.size() : 0) + " pairs");
            }
        }
        System.err.println("[DEBUG] === End annotations ===");
        // ========== END DEBUG ==========


        // Extract @Mixin targets - try BOTH visible and invisible
        extractMixinTargets(cn, info);

        return info;
    } catch (Exception e) {
        System.err.println("[ERROR] parseClassInfo failed for " + className + ": " + e.getMessage());
        e.printStackTrace();
        return null;
    }
}

/**
 * Helper method to extract @Mixin targets from either visible or invisible annotations
 */
private static void extractMixinTargets(ClassNode cn, ClassInfo info) {
    // Try both annotation lists
    List<AnnotationNode>[] annotationLists = new List[] { cn.visibleAnnotations, cn.invisibleAnnotations };
    String[] listNames = new String[] { "visible", "invisible" };
    
    for (int listIdx = 0; listIdx < annotationLists.length; listIdx++) {
        List<AnnotationNode> annotations = annotationLists[listIdx];
        if (annotations == null) continue;
        
        for (AnnotationNode ann : annotations) {
            if (ann.desc == null) continue;
            
            // Try matching with different descriptor formats
            if (ann.desc.contains("org/spongepowered/asm/mixin/Mixin")) {
                System.err.println("[DEBUG] Found @Mixin in " + listNames[listIdx] + "Annotations! desc=" + ann.desc);
                
                if (ann.values == null) {
                    System.err.println("[DEBUG]   WARNING: ann.values is null!");
                    continue;
                }
                
                System.err.println("[DEBUG]   Processing " + ann.values.size() + " value pairs");
                
                for (int i = 0; i < ann.values.size(); i += 2) {
                    Object keyObj = ann.values.get(i);
                    Object value = ann.values.get(i + 1);
                    
                    if (!(keyObj instanceof String)) {
                        System.err.println("[DEBUG]   WARNING: key is not String: " + keyObj);
                        continue;
                    }
                    String key = (String) keyObj;
                    
                    System.err.println("[DEBUG]   Key: '" + key + "' | Value type: " + 
                        (value != null ? value.getClass().getName() : "null"));
                    
                    // Handle targets() -> List<String>
                    if ("targets".equals(key) && value instanceof List) {
                        @SuppressWarnings("unchecked")
                        List<String> stringTargets = (List<String>) value;
                        for (String target : stringTargets) {
                            if (target != null && !info.targets.contains(target)) {
                                info.targets.add(target);
                                System.err.println("[DEBUG]   ✓ Added target (string): " + target);
                            }
                        }
                    } 
                    // Handle value() -> Can be Type OR List<Type>
                    else if ("value".equals(key)) {
                        if (value instanceof org.objectweb.asm.Type) {
                            // Single Type (ej: @Mixin(CropBlock.class))
                            org.objectweb.asm.Type type = (org.objectweb.asm.Type) value;
                            System.err.println("[DEBUG]   value is single Type: sort=" + type.getSort() + 
                                ", internalName=" + type.getInternalName());
                            if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                                String targetClass = type.getClassName();
                                if (targetClass != null && !info.targets.contains(targetClass)) {
                                    info.targets.add(targetClass);
                                    System.err.println("[DEBUG]   ✓ Added target (single Type): " + targetClass);
                                }
                            }
                        } 
                        else if (value instanceof List) {
                            // List<Type> (ej: @Mixin({A.class, B.class}))
                            @SuppressWarnings("unchecked")
                            List<Object> typeValues = (List<Object>) value;
                            System.err.println("[DEBUG]   value is List with " + typeValues.size() + " items");
                            for (Object tv : typeValues) {
                                if (tv instanceof org.objectweb.asm.Type) {
                                    org.objectweb.asm.Type type = (org.objectweb.asm.Type) tv;
                                    if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                                        String targetClass = type.getClassName();
                                        if (targetClass != null && !info.targets.contains(targetClass)) {
                                            info.targets.add(targetClass);
                                            System.err.println("[DEBUG]   ✓ Added target (List<Type>): " + targetClass);
                                        }
                                    }
                                }
                            }
                        } else {
                            System.err.println("[DEBUG]   WARNING: value is neither Type nor List: " + value);
                        }
                    }
                }
                
                System.err.println("[DEBUG] Final targets collected: " + info.targets);
                return; // Found and processed @Mixin
            }
        }
    }
    
    // If we get here, @Mixin was not found
    System.err.println("[WARN] @Mixin annotation NOT FOUND in class: " + info.className);
}
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    

    // ASM visitor to detect @Mixin annotation (core API)
    static class MixinDetectorVisitor extends ClassVisitor {
        boolean foundMixin = false;

        public MixinDetectorVisitor() {
            super(ASM_VERSION);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            if ("Lorg/spongepowered/asm/mixin/Mixin;".equals(desc)) {
                foundMixin = true;
            }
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
        private byte[] classBytes;

        public void setClassBytes(byte[] bytes) { this.classBytes = bytes; }

        public void instrument() {
            if (classBytes == null) return;
            
            try {
                ClassReader cr = new ClassReader(classBytes);
                ClassNode cn = new ClassNode(ASM_VERSION);
                cr.accept(cn, ClassReader.SKIP_FRAMES);

                // Crear UN solo visitor para toda la clase
                ReferenceCollectorVisitor collector = new ReferenceCollectorVisitor(this);

                // Visitar métodos (reutilizar el mismo collector)
                if (cn.methods != null) {
                    for (MethodNode method : cn.methods) {
                        if (method.instructions != null && method.instructions.size() > 0) {
                            method.accept(collector);
                        }
                    }
                }
                
                // Visitar campos: usar MÉTODOS DIRECTOS del collector, no nuevo visitor
                if (cn.fields != null) {
                    for (FieldNode field : cn.fields) {
                        if (field.desc != null) {
                            collector.addRefClassFromDescriptor(field.desc);
                        }
                        if (field.signature != null) {
                            collector.addRefClassFromSignature(field.signature);
                        }
                    }
                }
                
                // Visitar anotaciones de la clase
                if (cn.visibleAnnotations != null) {
                    for (AnnotationNode ann : cn.visibleAnnotations) {
                        if (ann.desc != null) {
                            collector.addRefClassFromDescriptor(ann.desc);
                        }
                    }
                }
                
                // Visitar anotaciones de métodos
                if (cn.methods != null) {
                    for (MethodNode method : cn.methods) {
                        if (method.visibleAnnotations != null) {
                            for (AnnotationNode ann : method.visibleAnnotations) {
                                if (ann.desc != null) {
                                    collector.addRefClassFromDescriptor(ann.desc);
                                }
                            }
                        }
                    }
                }
                
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        
        
        
        
        
        
        
        
        

        public String getName() { return className; }
        public List<String> getTargets() { return targets; }
        public List<String> getRefClasses() { return refClasses; }
        public List<String> getRefMethods() { return methodRefs; }
        public List<String> getRefFields() { return fieldRefs; }
        public String getJarFile() { return jarFile; }
    }





    
 

// Reemplaza ReferenceCollectorVisitor con esta versión corregida:

static class ReferenceCollectorVisitor extends MethodVisitor {
    private final ClassInfo info;

    public ReferenceCollectorVisitor(ClassInfo info) {
        super(ASM_VERSION);
        this.info = info;
    }

    @Override
    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean itf) {
        info.methodRefs.add(owner.replace('/', '.') + "." + name + descriptor);
        addRefClass(owner);
        // DEBUG: System.err.println("[DEBUG] Method call: " + owner + "." + name);
    }

    @Override
    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
        info.fieldRefs.add(owner.replace('/', '.') + "." + name + ":" + descriptor);
        addRefClass(owner);
    }

    @Override
    public void visitTypeInsn(int opcode, String type) {
        // NEW, ANEWARRAY, CHECKCAST, INSTANCEOF
        if (type != null) {
            addRefClass(type);
        }
    }

    @Override
    public void visitMultiANewArrayInsn(String descriptor, int dims) {
        String elementType = descriptor;
        while (elementType.startsWith("[")) {
            elementType = elementType.substring(1);
        }
        if (!elementType.isEmpty()) {
            addRefClass(elementType);
        }
    }

    @Override
    public void visitLdcInsn(Object value) {
        if (value instanceof org.objectweb.asm.Type) {
            org.objectweb.asm.Type type = (org.objectweb.asm.Type) value;
            if (type.getSort() == org.objectweb.asm.Type.OBJECT || type.getSort() == org.objectweb.asm.Type.ARRAY) {
                String internalName = type.getInternalName();
                if (internalName != null) {
                    addRefClass(internalName);
                }
            }
        }
    }

    @Override
    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrapMethodHandle,
            Object... bootstrapMethodArguments) {
        addRefClassFromDescriptor(descriptor);
        for (Object arg : bootstrapMethodArguments) {
            if (arg instanceof org.objectweb.asm.Type) {
                org.objectweb.asm.Type type = (org.objectweb.asm.Type) arg;
                if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                    addRefClass(type.getInternalName());
                }
            }
        }
    }

    @Override
    public void visitLocalVariable(String name, String descriptor, String signature, Label start, Label end, int index) {
        if (signature != null) {
            addRefClassFromSignature(signature);
        } else if (descriptor != null) {
            addRefClassFromDescriptor(descriptor);
        }
    }

    @Override
    public AnnotationVisitor visitAnnotationDefault() {
        return new AnnotationRefCollector(info, null);
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        addRefClassFromDescriptor(descriptor);
        return new AnnotationRefCollector(info, descriptor);
    }

    @Override
    public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
        addRefClassFromDescriptor(descriptor);
        return new AnnotationRefCollector(info, descriptor);
    }

    @Override
    public void visitTryCatchBlock(Label start, Label end, Label handler, String type) {
        if (type != null) {
            addRefClass(type);
        }
    }

    @Override
    public AnnotationVisitor visitLocalVariableAnnotation(int typeRef, TypePath typePath, Label[] start, Label[] end,
            int[] index, String descriptor, boolean visible) {
        addRefClassFromDescriptor(descriptor);
        return new AnnotationRefCollector(info, descriptor);
    }

    @Override
    public AnnotationVisitor visitInsnAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
        addRefClassFromDescriptor(descriptor);
        return new AnnotationRefCollector(info, descriptor);
    }

    @Override
    public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
        addRefClassFromDescriptor(descriptor);
        return new AnnotationRefCollector(info, descriptor);
    }

    /**
     * Helper para agregar clase desde nombre interno (formato ASM: net/minecraft/Class)
     * O desde descriptor: Lnet/minecraft/Class;
     * O desde array: [Lnet/minecraft/Class;
     */
    private void addRefClass(String input) {
        if (input == null || input.isEmpty()) return;
        
        String name = input.trim();
        
        // 1. Remover prefijos de array [[... 
        while (name.startsWith("[")) {
            name = name.substring(1);
        }
        
        // 2. Remover formato descriptor L...; 
        if (name.startsWith("L") && name.endsWith(";") && name.length() > 2) {
            name = name.substring(1, name.length() - 1);
        }
        
        // 3. Filtrar tipos primitivos
        if (name.length() == 1 && "ZBCSIJFDV".indexOf(name.charAt(0)) >= 0) {
            return;
        }
        
        // 4. Validar que parezca una clase válida (tiene / o .)
        if (!name.contains("/") && !name.contains(".")) {
            return;
        }
        
        // 5. Convertir a formato Java: net/minecraft/Class -> net.minecraft.Class
        String className = name.replace('/', '.');
        
        // 6. Agregar si no existe (usando contains para evitar duplicados)
        if (!info.refClasses.contains(className)) {
            info.refClasses.add(className);
        }
    }

    /**
     * Parsear descriptor de método/campo para extraer clases referenciadas
     */
    private void addRefClassFromDescriptor(String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) return;
        
        try {
            // Usar ASM Type para parsear correctamente
            org.objectweb.asm.Type type = org.objectweb.asm.Type.getType(descriptor);
            addRefClassFromType(type);
        } catch (Exception e) {
            // Fallback: buscar patrones L...; manualmente
            int pos = 0;
            while (pos < descriptor.length()) {
                int start = descriptor.indexOf('L', pos);
                if (start < 0) break;
                int end = descriptor.indexOf(';', start);
                if (end < 0) break;
                
                String internal = descriptor.substring(start + 1, end);
                addRefClass(internal); // addRefClass ya maneja el formato
                pos = end + 1;
            }
        }
    }

    /**
     * Extraer clases desde un Type de ASM
     */
    private void addRefClassFromType(org.objectweb.asm.Type type) {
        if (type == null) return;
        switch (type.getSort()) {
            case org.objectweb.asm.Type.OBJECT:
                addRefClass(type.getInternalName());
                break;
            case org.objectweb.asm.Type.ARRAY:
                org.objectweb.asm.Type elementType = type.getElementType();
                if (elementType.getSort() == org.objectweb.asm.Type.OBJECT) {
                    addRefClass(elementType.getInternalName());
                }
                break;
            case org.objectweb.asm.Type.METHOD:
                for (org.objectweb.asm.Type argType : type.getArgumentTypes()) {
                    addRefClassFromType(argType);
                }
                addRefClassFromType(type.getReturnType());
                break;
        }
    }

    /**
     * Parsear firma genérica (con <T>, extends, etc.)
     */
    private void addRefClassFromSignature(String signature) {
        if (signature == null || signature.isEmpty()) return;
        
        // Buscar patrones L...; en la firma
        int pos = 0;
        while (pos < signature.length()) {
            int start = signature.indexOf('L', pos);
            if (start < 0) break;
            int end = signature.indexOf(';', start);
            if (end < 0) break;
            
            String internal = signature.substring(start + 1, end);
            // Ignorar variables de tipo genérico (T, E, K, V, etc.)
            if (internal.length() != 1 || !"ABCDEFGHIJKLMNOPQRSTUVWXYZ".contains(internal)) {
                addRefClass(internal);
            }
            pos = end + 1;
        }
    }
}
    
    
    
    
    
    
    
    
    
    
    

    /**
     * Visitor para recolectar referencias dentro de anotaciones
     */
    static class AnnotationRefCollector extends AnnotationVisitor {
        private final ClassInfo info;
        @SuppressWarnings("unused")
        private final String annotationDesc;

        public AnnotationRefCollector(ClassInfo info, String annotationDesc) {
            super(ASM_VERSION);
            this.info = info;
            this.annotationDesc = annotationDesc;
        }

        @Override
        public void visit(String name, Object value) {
            if (value instanceof org.objectweb.asm.Type) {
                org.objectweb.asm.Type type = (org.objectweb.asm.Type) value;
                if (type.getSort() == org.objectweb.asm.Type.OBJECT) {
                    String className = type.getClassName();
                    if (!info.refClasses.contains(className)) {
                        info.refClasses.add(className);
                    }
                }
            }
        }

        @Override
        public void visitEnum(String name, String descriptor, String value) {
            addRefFromDesc(descriptor);
        }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String descriptor) {
            addRefFromDesc(descriptor);
            return new AnnotationRefCollector(info, descriptor);
        }

        @Override
        public AnnotationVisitor visitArray(String name) {
            return new AnnotationRefCollector(info, annotationDesc);
        }

        private void addRefFromDesc(String descriptor) {
            if (descriptor != null && descriptor.startsWith("L")) {
                int end = descriptor.indexOf(';');
                if (end > 0) {
                    String internal = descriptor.substring(1, end);
                    String className = internal.replace('/', '.');
                    if (!info.refClasses.contains(className)) {
                        info.refClasses.add(className);
                    }
                }
            }
        }
    }
    
    
    
    
    
    
    
    
    
    
    
    

    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
    
}