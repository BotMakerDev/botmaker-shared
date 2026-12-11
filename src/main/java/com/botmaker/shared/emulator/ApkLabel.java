// SPDX-FileCopyrightText: 2026 LiQiyeDev
// SPDX-License-Identifier: PolyForm-Noncommercial-1.0.0

package com.botmaker.shared.emulator;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;

import static com.botmaker.shared.emulator.ApkZip.int32;
import static com.botmaker.shared.emulator.ApkZip.uint16;

/**
 * An app's name — "Clash of Clans", not {@code com.supercell.clashofclans} — read out of its APK <b>without
 * downloading the APK</b> ({@link ApkZip}).
 *
 * <p>Android has no shell command that prints it: the name is {@code <application android:label>} in the
 * compiled manifest, which is binary XML, and nearly always a reference into {@code resources.arsc}, the
 * compiled resource table. So this reads both and follows the reference: the manifest's string pool and the
 * {@code application} element give the label's resource id, then the table's package, type and entry give the
 * string, in the default language when there is one ("en" next, then any). Only the formats' few chunks on that
 * path are understood; anything else is skipped by its declared size.
 *
 * <p>Never throws: an unreadable archive, a label in the framework's resources, or a format this does not know
 * is {@code null}, and the caller shows the package as it did before.
 */
final class ApkLabel {

    /** A manifest larger than this is not one; the cap keeps a bad entry from pulling megabytes. */
    private static final int MANIFEST_MAX = 4 << 20;
    /** {@code resources.arsc} is read whole; a game's is a few megabytes, and over this it is not worth it. */
    private static final int TABLE_MAX = 32 << 20;

    private static final int RES_STRING_POOL = 0x0001;
    private static final int RES_TABLE = 0x0002;
    private static final int RES_XML = 0x0003;
    private static final int RES_XML_START_ELEMENT = 0x0102;
    private static final int RES_XML_RESOURCE_MAP = 0x0180;
    private static final int RES_TABLE_PACKAGE = 0x0200;
    private static final int RES_TABLE_TYPE = 0x0201;

    private static final int TYPE_REFERENCE = 0x01;
    private static final int TYPE_STRING = 0x03;
    /** {@code android:label}'s attribute id, which names it in the manifest whatever its string says. */
    private static final int ATTR_LABEL = 0x01010001;
    /** {@code android:versionCode} and {@code android:versionName}, on {@code <manifest>}. */
    private static final int ATTR_VERSION_CODE = 0x0101021b, ATTR_VERSION_NAME = 0x0101021c;
    /** A decimal or hexadecimal integer: the types a {@code versionCode} is compiled as. */
    private static final int TYPE_INT_DEC = 0x10, TYPE_INT_HEX = 0x11;
    private static final int NO_ENTRY = 0xFFFFFFFF;
    /** {@code android:name} and {@code android:value}, on {@code <meta-data>}. */
    private static final int ATTR_NAME = 0x01010003, ATTR_VALUE = 0x01010024;
    /**
     * The meta-data Google Play services' client library merges into an app's manifest: the services version the app
     * was built against, which its library compares with the device's before any call.
     */
    static final String PLAY_SERVICES_VERSION = "com.google.android.gms.version";

    private ApkLabel() {}

    /** The app's label, or {@code null}. */
    static String read(ApkZip.Reader reader) {
        String label = read(reader, ApkZip.entries(reader));
        return label == null || label.isEmpty() ? null : label;
    }

    /**
     * As {@link #read(ApkZip.Reader)}, over a directory already read, telling the two failures apart: {@code ""}
     * when the files were read and name nothing (no label, one in the framework's resources, a format this does
     * not know), {@code null} when a file couldn't be read whole — a short read from a busy device, worth asking
     * again.
     */
    static String read(ApkZip.Reader reader, java.util.List<ApkZip.Entry> entries) {
        try {
            ApkZip.Entry manifestEntry = ApkZip.find(entries, "AndroidManifest.xml");
            if (manifestEntry == null) return "";
            byte[] manifest = ApkZip.bytes(reader, manifestEntry, MANIFEST_MAX);
            if (manifest == null) return null;
            Label label = manifestLabel(manifest);
            if (label == null) return "";
            if (label.text() != null) return label.text();
            ApkZip.Entry tableEntry = ApkZip.find(entries, "resources.arsc");
            if (tableEntry == null) return "";
            byte[] table = ApkZip.bytes(reader, tableEntry, TABLE_MAX);
            if (table == null) return tableEntry.uncompressedSize() > TABLE_MAX ? "" : null;
            String text = resolve(table, label.resource());
            return text == null ? "" : text;
        } catch (Exception e) {
            return null;
        }
    }

    /** What {@code android:label} holds: the text itself, or the resource id of a string. */
    record Label(String text, int resource) {}

    /** {@code <application android:label>} in a compiled manifest, or {@code null}. Pure, for the tests. */
    static Label manifestLabel(byte[] xml) {
        Element application = element(xml, "application");
        return application == null ? null : attribute(xml, application.ext(), application.strings(), application.ids());
    }

    /**
     * {@code <manifest package>} in a compiled manifest — the app's package, which every split of it repeats — or
     * {@code null}. Pure, for the tests.
     */
    static String manifestPackage(byte[] xml) {
        Element manifest = element(xml, "manifest");
        if (manifest == null) return null;
        int ext = manifest.ext();
        int start = uint16(xml, ext + 8);
        int width = uint16(xml, ext + 10);
        int count = uint16(xml, ext + 12);
        for (int i = 0; i < count; i++) {
            int a = ext + start + i * width;
            if (!"package".equals(manifest.strings().get(int32(xml, a + 4)))) continue;
            String value = manifest.strings().get(int32(xml, a + 8));
            return value == null || value.isBlank() ? null : value;
        }
        return null;
    }

    /**
     * An app's version as its manifest says it.
     *
     * @param code the {@code versionCode} Android compares to tell newer from older, {@code 0} when absent
     * @param name the {@code versionName} people read, or {@code null}
     */
    record Version(long code, String name) {
        static final Version NONE = new Version(0, null);
    }

    /** {@code <manifest android:versionCode android:versionName>} in a compiled manifest. Pure, for the tests. */
    static Version manifestVersion(byte[] xml) {
        Element manifest = element(xml, "manifest");
        if (manifest == null) return Version.NONE;
        int ext = manifest.ext();
        int start = uint16(xml, ext + 8);
        int width = uint16(xml, ext + 10);
        int count = uint16(xml, ext + 12);
        long code = 0;
        String name = null;
        for (int i = 0; i < count; i++) {
            int a = ext + start + i * width;
            int attribute = int32(xml, a + 4);
            int dataType = xml[a + 15] & 0xFF;
            int data = int32(xml, a + 16);
            if (named(manifest, attribute, ATTR_VERSION_CODE, "versionCode")) {
                if (dataType == TYPE_INT_DEC || dataType == TYPE_INT_HEX) code = Integer.toUnsignedLong(data);
            } else if (named(manifest, attribute, ATTR_VERSION_NAME, "versionName")) {
                String text = manifest.strings().get(dataType == TYPE_STRING ? data : int32(xml, a + 8));
                name = text == null || text.isBlank() ? null : text;
            }
        }
        return new Version(code, name);
    }

    /** Whether attribute name {@code index} is the framework attribute {@code id}, by its id or else its name. */
    private static boolean named(Element element, int index, int id, String name) {
        int[] ids = element.ids();
        return (index >= 0 && index < ids.length && ids[index] == id)
                || (name.equals(element.strings().get(index)) && (index < 0 || index >= ids.length || ids[index] == 0));
    }

    /** A start element: where its attribute extension begins, and the document's strings and resource ids. */
    private record Element(int ext, StringPool strings, int[] ids) {}

    /** The first start element named {@code name} in compiled XML, or {@code null}. */
    private static Element element(byte[] xml, String name) {
        List<Element> found = elements(xml, name, true);
        return found.isEmpty() ? null : found.getFirst();
    }

    /**
     * The start elements named {@code name} in compiled XML, only the first when {@code first}; those before a
     * malformed chunk, none when the document isn't XML.
     */
    private static List<Element> elements(byte[] xml, String name, boolean first) {
        if (xml == null || xml.length < 8 || uint16(xml, 0) != RES_XML) return List.of();
        List<Element> found = new ArrayList<>();
        StringPool strings = null;
        int[] ids = new int[0];
        int p = uint16(xml, 2);
        while (p + 8 <= xml.length) {
            int type = uint16(xml, p);
            int size = int32(xml, p + 4);
            if (size < 8 || p + size > xml.length) return found; // a damaged tail keeps what came before it
            if (type == RES_STRING_POOL) {
                strings = StringPool.at(xml, p);
            } else if (type == RES_XML_RESOURCE_MAP) {
                ids = new int[(size - uint16(xml, p + 2)) / 4];
                for (int i = 0; i < ids.length; i++) ids[i] = int32(xml, p + uint16(xml, p + 2) + 4 * i);
            } else if (type == RES_XML_START_ELEMENT && strings != null) {
                int ext = p + uint16(xml, p + 2);
                if (name.equals(strings.get(int32(xml, ext + 4)))) {
                    found.add(new Element(ext, strings, ids));
                    if (first) return found;
                }
            }
            p += size;
        }
        return found;
    }

    /** A typed value as compiled XML or a resource table holds it: its data type and its 32 bits. */
    record Typed(int type, int data) {}

    /**
     * {@code <meta-data android:name="<name>" android:value>} in a compiled manifest: the value as compiled (an
     * integer, a string index, a resource reference), or {@code null} when no such meta-data. Pure, for the tests.
     */
    static Typed metaData(byte[] xml, String name) {
        for (Element meta : elements(xml, "meta-data", false)) {
            int ext = meta.ext();
            int start = uint16(xml, ext + 8);
            int width = uint16(xml, ext + 10);
            int count = uint16(xml, ext + 12);
            boolean named = false;
            Typed value = null;
            for (int i = 0; i < count; i++) {
                int a = ext + start + i * width;
                int attribute = int32(xml, a + 4);
                int dataType = xml[a + 15] & 0xFF;
                int data = int32(xml, a + 16);
                if (named(meta, attribute, ATTR_NAME, "name")) {
                    named = name.equals(meta.strings().get(dataType == TYPE_STRING ? data : int32(xml, a + 8)));
                } else if (named(meta, attribute, ATTR_VALUE, "value")) {
                    value = new Typed(dataType, data);
                }
            }
            if (named && value != null) return value;
        }
        return null;
    }

    /**
     * The Google Play services version an APK was built against ({@link #PLAY_SERVICES_VERSION}, an integer or a
     * reference to one), empty when it declares none or the APK doesn't read. Never throws.
     */
    static OptionalLong playServicesNeeded(ApkZip.Reader reader) {
        try {
            var entries = ApkZip.entries(reader);
            ApkZip.Entry manifestEntry = ApkZip.find(entries, "AndroidManifest.xml");
            if (manifestEntry == null) return OptionalLong.empty();
            Typed value = metaData(ApkZip.bytes(reader, manifestEntry, MANIFEST_MAX), PLAY_SERVICES_VERSION);
            if (value == null) return OptionalLong.empty();
            if (integer(value.type())) return OptionalLong.of(Integer.toUnsignedLong(value.data()));
            if (value.type() != TYPE_REFERENCE) return OptionalLong.empty();
            ApkZip.Entry tableEntry = ApkZip.find(entries, "resources.arsc");
            return tableEntry == null ? OptionalLong.empty()
                    : resolveInteger(ApkZip.bytes(reader, tableEntry, TABLE_MAX), value.data());
        } catch (Exception e) {
            return OptionalLong.empty();
        }
    }

    private static boolean integer(int type) {
        return type == TYPE_INT_DEC || type == TYPE_INT_HEX;
    }

    /**
     * What an APK file on this computer says about itself: its package and its name, or {@code null} when it is
     * not an APK. The name is {@code null} when it has none of its own.
     */
    static ApkFacts facts(ApkZip.Reader reader) {
        try {
            var entries = ApkZip.entries(reader);
            ApkZip.Entry manifestEntry = ApkZip.find(entries, "AndroidManifest.xml");
            if (manifestEntry == null) return null;
            byte[] manifest = ApkZip.bytes(reader, manifestEntry, MANIFEST_MAX);
            String pkg = manifestPackage(manifest);
            if (pkg == null) return null;
            String label = read(reader, entries);
            return new ApkFacts(pkg, label == null || label.isEmpty() ? null : label, manifestVersion(manifest));
        } catch (Exception e) {
            return null;
        }
    }

    /** An APK's package, its name ({@code null} when it declares none) and its version. */
    record ApkFacts(String packageName, String label, Version version) {}

    private static Label attribute(byte[] xml, int ext, StringPool strings, int[] ids) {
        int start = uint16(xml, ext + 8);
        int width = uint16(xml, ext + 10);
        int count = uint16(xml, ext + 12);
        for (int i = 0; i < count; i++) {
            int a = ext + start + i * width;
            int name = int32(xml, a + 4);
            boolean label = (name >= 0 && name < ids.length && ids[name] == ATTR_LABEL)
                    || ("label".equals(strings.get(name)) && (name >= ids.length || ids[name] == 0));
            if (!label) continue;
            int rawValue = int32(xml, a + 8);
            int dataType = xml[a + 15] & 0xFF;
            int data = int32(xml, a + 16);
            if (dataType == TYPE_REFERENCE) return new Label(null, data);
            String text = strings.get(dataType == TYPE_STRING ? data : rawValue);
            return text == null || text.isBlank() ? null : new Label(text, 0);
        }
        return null;
    }

    /** The string resource {@code id} names in a compiled resource table, or {@code null}. Pure, for the tests. */
    static String resolve(byte[] table, int id) {
        Resolved resolved = chase(table, id);
        return resolved == null || resolved.value().type() != TYPE_STRING ? null
                : resolved.values().get(resolved.value().data());
    }

    /** The integer resource {@code id} names in a compiled resource table, or empty. Pure, for the tests. */
    static OptionalLong resolveInteger(byte[] table, int id) {
        Resolved resolved = chase(table, id);
        return resolved == null || !integer(resolved.value().type()) ? OptionalLong.empty()
                : OptionalLong.of(Integer.toUnsignedLong(resolved.value().data()));
    }

    /** A value a reference led to, and the table's strings, which a string value indexes. */
    private record Resolved(Value value, StringPool values) {}

    /** The value resource {@code id} names, references followed up to four deep, or {@code null}. */
    private static Resolved chase(byte[] table, int id) {
        if (table == null || table.length < 12 || uint16(table, 0) != RES_TABLE) return null;
        StringPool values = null;
        for (int depth = 0; depth < 4; depth++) {
            int p = uint16(table, 2);
            Value best = null;
            while (p + 8 <= table.length) {
                int type = uint16(table, p);
                int size = int32(table, p + 4);
                if (size < 8 || p + size > table.length) return null;
                if (type == RES_STRING_POOL && values == null) {
                    values = StringPool.at(table, p);
                } else if (type == RES_TABLE_PACKAGE && int32(table, p + 8) == (id >>> 24)) {
                    best = inPackage(table, p, size, id);
                }
                p += size;
            }
            if (best == null || values == null) return null;
            if (best.type() != TYPE_REFERENCE) return new Resolved(best, values);
            id = best.data();
        }
        return null;
    }

    /** One entry's value, and how well its configuration suits a name shown to a user (higher is better). */
    private record Value(int type, int data, int score) {}

    private static Value inPackage(byte[] table, int pkg, int pkgSize, int id) {
        int typeId = (id >> 16) & 0xFF;
        int index = id & 0xFFFF;
        Value best = null;
        int q = pkg + uint16(table, pkg + 2);
        while (q + 8 <= pkg + pkgSize) {
            int size = int32(table, q + 4);
            if (size < 8 || q + size > pkg + pkgSize) return best;
            if (uint16(table, q) == RES_TABLE_TYPE && (table[q + 8] & 0xFF) == typeId) {
                Value value = entry(table, q, index);
                if (value != null && (best == null || value.score() > best.score())) best = value;
            }
            q += size;
        }
        return best;
    }

    /**
     * Entry {@code index} of one {@code ResTable_type} chunk, in any of its three offset layouts (32-bit, 16-bit,
     * sparse) and two entry layouts (full, compact), or {@code null} when this configuration doesn't have it.
     */
    private static Value entry(byte[] table, int q, int index) {
        int headerSize = uint16(table, q + 2);
        int flags = table[q + 9] & 0xFF;
        int count = int32(table, q + 12);
        int entriesStart = int32(table, q + 16);
        int offsets = q + headerSize;
        int offset = NO_ENTRY;
        if ((flags & 0x01) != 0) {
            for (int i = 0; i < count; i++) {
                if (uint16(table, offsets + 4 * i) == index) {
                    offset = uint16(table, offsets + 4 * i + 2) * 4;
                    break;
                }
            }
        } else if (index < count) {
            if ((flags & 0x02) != 0) {
                int half = uint16(table, offsets + 2 * index);
                offset = half == 0xFFFF ? NO_ENTRY : half * 4;
            } else {
                offset = int32(table, offsets + 4 * index);
            }
        }
        if (offset == NO_ENTRY) return null;
        int e = q + entriesStart + offset;
        if (e + 8 > table.length) return null;
        int entryFlags = uint16(table, e + 2);
        int score = score(table, q + 20);
        if ((entryFlags & 0x08) != 0) {
            return new Value((entryFlags >> 8) & 0xFF, int32(table, e + 4), score);
        }
        if ((entryFlags & 0x01) != 0) return null;
        int v = e + uint16(table, e);
        if (v + 8 > table.length) return null;
        return new Value(table[v + 3] & 0xFF, int32(table, v + 4), score);
    }

    /** No language (the default strings) first, then English, then any other. */
    private static int score(byte[] table, int config) {
        if (config + 12 > table.length || int32(table, config) < 12) return 1;
        int language = uint16(table, config + 8);
        if (language == 0) return 3;
        return table[config + 8] == 'e' && table[config + 9] == 'n' ? 2 : 1;
    }

    /** A {@code ResStringPool}, its strings decoded only when asked for. */
    private record StringPool(byte[] bytes, int at, int count, boolean utf8, int stringsStart) {

        static StringPool at(byte[] bytes, int p) {
            int count = int32(bytes, p + 8);
            boolean utf8 = (int32(bytes, p + 16) & 0x100) != 0;
            return new StringPool(bytes, p, count, utf8, int32(bytes, p + 20));
        }

        String get(int index) {
            if (index < 0 || index >= count) return null;
            try {
                int s = at + stringsStart + int32(bytes, at + uint16(bytes, at + 2) + 4 * index);
                if (utf8) {
                    s += (bytes[s] & 0x80) != 0 ? 2 : 1; // its length in UTF-16 units, which UTF-8 doesn't need
                    int length = bytes[s] & 0xFF;
                    if ((length & 0x80) != 0) {
                        length = ((length & 0x7F) << 8) | (bytes[s + 1] & 0xFF);
                        s += 2;
                    } else {
                        s += 1;
                    }
                    return new String(bytes, s, length, StandardCharsets.UTF_8);
                }
                int length = uint16(bytes, s);
                if ((length & 0x8000) != 0) {
                    length = ((length & 0x7FFF) << 16) | uint16(bytes, s + 2);
                    s += 4;
                } else {
                    s += 2;
                }
                return new String(bytes, s, 2 * length, StandardCharsets.UTF_16LE);
            } catch (RuntimeException e) {
                return null;
            }
        }
    }
}
