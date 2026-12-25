package me.matl114.utils;

import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableMap;
import com.google.gson.*;
import com.mojang.serialization.JsonOps;
import java.io.File;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import me.matl114.renderer.TextRenderers;
import me.matl114.utils.chat.SimpleOrderedTextVisitor;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.*;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.util.Unit;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.mutable.MutableBoolean;
import org.apache.commons.lang3.mutable.MutableFloat;
import org.apache.commons.lang3.mutable.MutableObject;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class ChatUtils {
    private static final Minecraft mc = Minecraft.getInstance();

    public static boolean isHighSurrogate(char c) {
        return c >= 0xD800 && c <= 0xDBFF;
    }

    public static boolean isLowSurrogate(char c) {
        return c >= 0xDC00 && c <= 0xDFFF;
    }

    // 判断字符是否是普通字符（BMP字符，且不在代理对范围内）
    public static boolean isNormalCharacter(char c) {
        return (!isHighSurrogate(c) && !isLowSurrogate(c));
    }

    public static String toUnicodedString(String str) {
        StringBuilder unicodeStr = new StringBuilder();

        // 遍历字符串中的每个字符，转换为 Unicode 编码格式
        for (int i = 0; i < str.length(); i++) {
            char ch = str.charAt(i);
            // 将每个字符转换为 Unicode 编码形式，格式
            unicodeStr.append(toFullWidth(ch));
        }
        return unicodeStr.toString();
    }

    public static char toFullWidth(char c) {

        if (c >= 'a' && c <= 'z') {
            // 转换为全角字母
            return ((char) (c + 0xFEE0));
        } else if (c >= 'A' && c <= 'Z') {
            // 转换为全角字母
            return ((char) (c + 0xFEE0));
        } else if (c >= '0' && c <= '9') {
            // 转换为全角数字
            return ((char) (c + 0xFEE0));
        } else {
            // 其他字符保持不变
            return c;
        }
    }

    private static final Pattern FORMAT_PATTERN = Pattern.compile("(§[0-9a-fk-orx])|(\\n)", Pattern.CASE_INSENSITIVE);
    private static final Style EMPTY =
            Style.EMPTY.withItalic(false); // Paper - Improve Legacy Component serialization size
    private static final Style RESET = Style.EMPTY
            .withBold(false)
            .withItalic(false)
            .withUnderlined(false)
            .withStrikethrough(false)
            .withObfuscated(false);
    private static final Map<Character, ChatFormatting> formatMap;
    private static final Map<TextColor, ChatFormatting> colorToFormat;

    static {
        ImmutableMap.Builder<Character, ChatFormatting> builder = ImmutableMap.builder();
        for (ChatFormatting format : ChatFormatting.values()) {
            builder.put(Character.toLowerCase(format.toString().charAt(1)), format);
        }
        formatMap = builder.build();
        colorToFormat = new HashMap<>();
        // 26.2 移除了 TextColor.LEGACY_FORMAT_TO_COLOR，改为逐个用 fromLegacyFormat 构建映射
        for (ChatFormatting format : ChatFormatting.values()) {
            TextColor legacyColor = TextColor.fromLegacyFormat(format);
            if (legacyColor != null) {
                colorToFormat.put(legacyColor, format);
            }
        }
    }

    public static MutableComponent textFromLegacyString(String value) {
        if (value == null) {
            return Component.empty();
        }
        //        MutableText base = Text.empty();
        //        // Object currentStyle = ChatEnum.STYLE_EMPTY;
        //        Style currentStyle = EMPTY;
        TextBuilder builder = new TextBuilder();
        builder.withLegacy(value);
        return builder.end().build();
    }

    public static List<Component> multiLineTextFromLegacyString(String value, int widthLimit) {
        if (value == null) {
            return List.of();
        }
        List<Component> texts = new ArrayList<>();
        MutableFloat width = new MutableFloat(0.0);
        // MutableText base = Text.empty();
        TextBuilder builder = new TextBuilder();
        // Object currentStyle = ChatEnum.STYLE_EMPTY;
        // Style currentStyle = EMPTY;
        Matcher matcher = FORMAT_PATTERN.matcher(value);
        String match = null;
        StringBuilder hexColor = null;
        int currentIndex = 0;
        boolean hasReset = false;
        boolean needsAdd = false;
        find_any:
        while (matcher.find()) {
            int groupId = 0;
            while ((match = matcher.group(++groupId)) == null) {}
            int index = matcher.start(groupId);
            if (index > currentIndex) {
                String additionString = value.substring(currentIndex, index);
                needsAdd = false;
                while (true) {
                    int idx = cutStringWithWidth(additionString, builder.currentStyle(), widthLimit, width);
                    if (idx == additionString.length()) {
                        builder.with(additionString);
                        //                        Text addition = Text.literal(additionString).setStyle(currentStyle);
                        //                        base.append(addition);
                        break;
                    } else {
                        if (idx != 0) {
                            builder.with(additionString.substring(0, idx));
                            //                            Text addition = Text.literal(additionString.substring(0, idx))
                            //                                    .setStyle(currentStyle);
                            //                            base.append(addition);
                        }
                        texts.add(builder.end().build());
                        // switch line
                        width.setValue(0.0F);
                        additionString = additionString.substring(idx);
                    }
                }
                currentIndex = index;
            }
            switch (groupId) {
                case 1:
                    char c = match.toLowerCase(java.util.Locale.ENGLISH).charAt(1);
                    if (c == 'x') {
                        hexColor = new StringBuilder("#");
                    } else if (hexColor != null) {
                        hexColor.append(c);
                        if (hexColor.length() == 7) {
                            builder.withStyle(RESET.withColor(TextColor.parseColor(hexColor.toString())
                                    .result()
                                    .get()));
                            hexColor = null;
                        }
                    } else {
                        ChatFormatting format = formatMap.get(c);
                        if ((format.ordinal() >= 16) && format != ChatFormatting.RESET) {
                            switch (format) {
                                case BOLD:
                                    builder.withBold(true);
                                    // currentStyle = currentStyle.withBold(Boolean.TRUE);
                                    break;
                                case ITALIC:
                                    builder.withItalic(true);
                                    // currentStyle = currentStyle.withItalic(Boolean.TRUE);
                                    break;
                                case STRIKETHROUGH:
                                    builder.withStrikethrough(true);
                                    // currentStyle = currentStyle.withStrikethrough(Boolean.TRUE);
                                    break;
                                case UNDERLINE:
                                    builder.withUnderline(true);
                                    // currentStyle = currentStyle.withUnderline(Boolean.TRUE);
                                    break;
                                case OBFUSCATED:
                                    builder.withObfuscated(true);
                                    // currentStyle = currentStyle.withObfuscated(Boolean.TRUE);
                                    break;
                                default:
                                    throw new AssertionError("Unexpected message format");
                            }
                        } else { // Color resets formatting
                            // Paper start - Improve Legacy Component serialization size
                            builder.withReset(format, hasReset);
                            // Paper end - Improve Legacy Component serialization size
                        }
                    }
                    needsAdd = true;
                    break;
                case 2:
                    if (needsAdd) {
                        String additionString = value.substring(currentIndex, index);
                        while (true) {
                            int idx = cutStringWithWidth(additionString, builder.currentStyle(), widthLimit, width);
                            if (idx == additionString.length()) {
                                builder.with(additionString);
                                //                                Text addition =
                                // Text.literal(additionString).setStyle(currentStyle);
                                //                                base.append(addition);
                                break;
                            } else {
                                if (idx != 0) {
                                    builder.with(additionString.substring(0, idx));
                                    //                                    Text addition =
                                    // Text.literal(additionString.substring(0, idx))
                                    //                                            .setStyle(currentStyle);
                                    //                                    base.append(addition);
                                }
                                texts.add(builder.end().build());
                                // switch line
                                width.setValue(0.0F);
                                additionString = additionString.substring(idx);
                            }
                        }
                    }
                    // switch line
                    texts.add(builder.end().build());
                    width.setValue(0.0F);
                    needsAdd = false;
            }
            currentIndex = matcher.end(groupId);
        }
        int len = value.length();
        if (currentIndex < value.length() || needsAdd) {
            String additionString = value.substring(currentIndex, len);
            while (true) {
                int idx = cutStringWithWidth(additionString, builder.currentStyle(), widthLimit, width);
                if (idx == additionString.length()) {
                    builder.with(additionString);
                    //                    Text addition = Text.literal(additionString).setStyle(currentStyle);
                    //                    base.append(addition);
                    break;
                } else {
                    if (idx != 0) {
                        builder.with(additionString.substring(0, idx));
                        //                        Text addition =
                        //                                Text.literal(additionString.substring(0,
                        // idx)).setStyle(currentStyle);
                        //                        base.append(addition);
                    }
                    texts.add(builder.end().build());
                    // switch line
                    width.setValue(0.0F);
                    additionString = additionString.substring(idx);
                }
            }
            texts.add(builder.end().build());
        }
        return texts;
    }

    public static List<Component> splitToMultiLineText(Component text, int widthLimit) {
        List<Component> texts = new ArrayList<>();
        TextBuilder builder = new TextBuilder();
        MutableFloat width = new MutableFloat(0.0);
        //#if MC >= 260400
        //$$ text.visitUnbounded(
        //#else
        text.visit(
        //#endif
                ((style, asbString) -> {
                    builder.withStyle(style);
                    while (true) {
                        int idxRet = asbString.indexOf('\n');
                        String addString;
                        if (idxRet == -1) {
                            addString = asbString;
                        } else {
                            addString = asbString.substring(0, idxRet);
                            asbString = asbString.substring(idxRet + 1);
                        }
                        while (true) {
                            int idx = cutStringWithWidth(addString, style, widthLimit, width);
                            if (idx == addString.length()) {
                                builder.with(addString);
                                break;
                            } else {
                                if (idx != 0) {
                                    builder.with(addString.substring(0, idx));
                                    //                        Text addition =
                                    //                                Text.literal(additionString.substring(0,
                                    // idx)).setStyle(currentStyle);
                                    //                        base.append(addition);
                                }
                                texts.add(builder.end().build());
                                // switch line
                                width.setValue(0.0F);
                                addString = addString.substring(idx);
                            }
                        }
                        if (idxRet == -1) {
                            break;
                        } else {
                            texts.add(builder.end().build());
                            width.setValue(0.0F);
                        }
                    }
                    return Optional.empty();
                }),
                Style.EMPTY);
        if (width.floatValue() > 0.0F) {
            texts.add(builder.end().build());
        }
        return texts;
    }

    public static int cutStringWithWidth(String string, Style style, int limit, MutableFloat widthCounter) {
        int len = string.length();

        for (var i = 0; i < len; ++i) {
            int codepoint = string.codePointAt(i);
            FormattedCharSequence text = FormattedCharSequence.codepoint(codepoint, style);
            float wid = TextRenderers.get().getWidth(text);
            if (widthCounter.getValue() + wid > limit) {
                return i;
            }
            widthCounter.add(wid);
        }
        return len;
    }

    public static Stream<Component> textStream(Component comp) {
        return com.google.common.collect.Streams.concat(
                new Stream[] {Stream.of(comp), comp.getSiblings().stream().flatMap(ChatUtils::textStream)});
    }

    public static String textToLegacyString(Component component) {
        if (component == null) return "";
        StringBuilder out = new StringBuilder();

        boolean hadFormat = false;
        Iterator<Component> textIterator = textStream(component).iterator();
        while (textIterator.hasNext()) {
            Component c = textIterator.next();
            Style modi = c.getStyle();
            TextColor color = modi.getColor();
            if (c.getContents() != PlainTextContents.EMPTY || color != null) {
                if (color != null) {
                    ChatFormatting format = colorToFormat.get(color);
                    if (format != null) {
                        out.append(format);
                    } else {
                        out.append('§').append("x");
                        for (char magic : color.serialize().substring(1).toCharArray()) {
                            out.append('§').append(magic);
                        }
                    }
                    hadFormat = true;
                } else if (hadFormat) {
                    out.append("§r");
                    hadFormat = false;
                }
            }
            if (modi.isBold()) {
                out.append(ChatFormatting.BOLD);
                hadFormat = true;
            }
            if (modi.isItalic()) {
                out.append(ChatFormatting.ITALIC);
                hadFormat = true;
            }
            if (modi.isUnderlined()) {
                out.append(ChatFormatting.UNDERLINE);
                hadFormat = true;
            }
            if (modi.isStrikethrough()) {
                out.append(ChatFormatting.STRIKETHROUGH);
                hadFormat = true;
            }
            if (modi.isObfuscated()) {
                out.append(ChatFormatting.OBFUSCATED);
                hadFormat = true;
            }
            //#if MC >= 260400
            //$$ c.getContents().visitUnbounded((x) -> {
            //#else
            c.getContents().visit((x) -> {
            //#endif
                out.append(x);
                return Optional.empty();
            });
        }
        return out.toString();
    }

    public static String textToPlainString(Component component) {
        if (component == null) return "";
        StringBuilder out = new StringBuilder();
        //#if MC >= 260400
        //$$ component.visitUnbounded(
        //#else
        component.visit(
        //#endif
                ((style, asString) -> {
                    out.append(asString);
                    return Optional.empty();
                }),
                Style.EMPTY);
        return out.toString();
    }

    public static String removeColorCode(String str) {
        return str.replaceAll("§.", "");
    }

    public static String translatedTextToLegacyString(Component component) {
        if (component == null) return "";
        StringBuilder out = new StringBuilder();
        final MutableBoolean hadFormat = new MutableBoolean(false);
        //#if MC >= 260400
        //$$ component.visitUnbounded(
        //#else
        component.visit(
        //#endif
                (FormattedText.StyledContentConsumer<? extends Object>) (style, str) -> {
                    Style modi = style;
                    TextColor color = modi.getColor();
                    if (
                    // c.getContent() != PlainTextContent.EMPTY ||
                    color != null) {
                        if (color != null) {
                            ChatFormatting format = colorToFormat.get(color);
                            if (format != null) {
                                out.append(format);
                            } else {
                                out.append('§').append("x");
                                for (char magic : color.serialize().substring(1).toCharArray()) {
                                    out.append('§').append(magic);
                                }
                            }
                            hadFormat.setValue(true); // = true;
                        } else if (hadFormat.booleanValue()) {
                            out.append("§r");
                            hadFormat.setValue(false); // = false;
                        }
                    }
                    if (modi.isBold()) {
                        out.append(ChatFormatting.BOLD);
                        hadFormat.setValue(true); // = true;
                    }
                    if (modi.isItalic()) {
                        out.append(ChatFormatting.ITALIC);
                        hadFormat.setValue(true);
                    }
                    if (modi.isUnderlined()) {
                        out.append(ChatFormatting.UNDERLINE);
                        hadFormat.setValue(true);
                    }
                    if (modi.isStrikethrough()) {
                        out.append(ChatFormatting.STRIKETHROUGH);
                        hadFormat.setValue(true);
                    }
                    if (modi.isObfuscated()) {
                        out.append(ChatFormatting.OBFUSCATED);
                        hadFormat.setValue(true);
                    }
                    out.append(str);
                    return Optional.empty();
                },
                Style.EMPTY);
        //        for (var txt : text){
        //            txt.accept(((index, style, codePoint) -> {
        //
        //            }));
        //        }
        return out.toString();
    }

    public static String orderedTextToLegacyString(FormattedCharSequence... text) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder();
        MutableObject<Style> currentStyle = new MutableObject<>(null);
        final MutableBoolean hadFormat = new MutableBoolean(false);
        for (var txt : text) {
            txt.accept(((index, style, codePoint) -> {
                if (!Objects.equals(style, currentStyle.getValue())) {
                    // update only when change style
                    currentStyle.setValue(style);
                    Style modi = style;
                    TextColor color = modi.getColor();

                    if (color != null) {
                        ChatFormatting format = colorToFormat.get(color);
                        if (format != null) {
                            out.append(format);
                        } else {
                            out.append('§').append("x");
                            for (char magic : color.serialize().substring(1).toCharArray()) {
                                out.append('§').append(magic);
                            }
                        }
                        hadFormat.setValue(true); // = true;
                    } else if (hadFormat.booleanValue()) {
                        out.append("§r");
                        hadFormat.setValue(false); // = false;
                    }

                    if (modi.isBold()) {
                        out.append(ChatFormatting.BOLD);
                        hadFormat.setValue(true); // = true;
                    }
                    if (modi.isItalic()) {
                        out.append(ChatFormatting.ITALIC);
                        hadFormat.setValue(true);
                    }
                    if (modi.isUnderlined()) {
                        out.append(ChatFormatting.UNDERLINE);
                        hadFormat.setValue(true);
                    }
                    if (modi.isStrikethrough()) {
                        out.append(ChatFormatting.STRIKETHROUGH);
                        hadFormat.setValue(true);
                    }
                    if (modi.isObfuscated()) {
                        out.append(ChatFormatting.OBFUSCATED);
                        hadFormat.setValue(true);
                    }
                }

                out.appendCodePoint(codePoint);
                return true;
            }));
        }
        return out.toString();
    }

    public static String translateAlternateColorCodes(
            char altColorChar, char translateTo, @NotNull String textToTranslate) {
        Preconditions.checkArgument(textToTranslate != null, "Cannot translate null text");

        char[] b = textToTranslate.toCharArray();
        for (int i = 0; i < b.length - 1; i++) {
            if (b[i] == altColorChar && "0123456789AaBbCcDdEeFfKkLlMmNnOoRrXx".indexOf(b[i + 1]) > -1) {
                b[i] = translateTo;
                b[i + 1] = Character.toLowerCase(b[i + 1]);
            }
        }
        return new String(b);
    }

    public static String textToString(Component com) {
        try {
            String val = textToLegacyString(com);
            return translateAlternateColorCodes('§', '&', val);
        } catch (Throwable e) {
            return "";
        }
    }

    public static MutableComponent stringToText(String origin) {
        try {
            String val = translateAlternateColorCodes('&', '§', origin);
            return textFromLegacyString(val);
        } catch (Throwable e) {
            return Component.empty();
        }
    }

    public static Component getDisplayedLocation(double x, double z) {
        String suffixDirection = "";
        if (mc.player != null) {
            int xsgn = (int) MathUtils.sgn(x - mc.player.getX());
            int zsgn = (int) MathUtils.sgn(z - mc.player.getZ());
            suffixDirection = "\n" + MathUtils.getDirectionName(xsgn, zsgn) + " " + "X" + (xsgn >= 0 ? "+" : "-") + "Z"
                    + (zsgn >= 0 ? "+" : "-");
        }
        return Component.literal("[%.2f,~,%.2f]".formatted(x, z))
                .setStyle(Style.EMPTY
                        .withClickEvent(new ClickEvent.CopyToClipboard("%.2f ~ %.2f".formatted(x, z)))
                        .withHoverEvent(
                                new HoverEvent.ShowText(Component.literal("click to copy coord" + suffixDirection))))
                .withStyle(ChatFormatting.GREEN);
    }

    public static Component getDisplayedLocation(Vec3 vec3d) {
        return getDisplayedLocation(vec3d.x, vec3d.y, vec3d.z);
    }

    public static Component getDisplayedLocationDouble(Vec3 vec3d) {
        return getDisplayedLocationDouble(vec3d.x, vec3d.y, vec3d.z);
    }

    public static Component getDisplayedLocationDouble(double x, double y, double z) {
        String suffixDirection = "";
        if (mc.player != null) {
            int xsgn = (int) MathUtils.sgn(x - mc.player.getX());
            int zsgn = (int) MathUtils.sgn(z - mc.player.getZ());
            suffixDirection = "\n" + MathUtils.getDirectionName(xsgn, zsgn) + " " + "X" + (xsgn >= 0 ? "+" : "-") + "Z"
                    + (zsgn >= 0 ? "+" : "-");
        }
        return Component.literal("[%.2f,%.2f,%.2f]".formatted(x, y, z))
                .setStyle(Style.EMPTY
                        .withClickEvent(new ClickEvent.CopyToClipboard("%.2f %.2f %.2f".formatted(x, y, z)))
                        .withHoverEvent(
                                new HoverEvent.ShowText(Component.literal("click to copy coord" + suffixDirection))))
                .withStyle(ChatFormatting.GREEN);
    }

    public static Component getDisplayedLong(long l) {
        return Component.literal("[" + Long.toString(l) + "]")
                .setStyle(Style.EMPTY
                        .withClickEvent(new ClickEvent.CopyToClipboard(Long.toString(l)))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("click to copy coord"))))
                .withStyle(ChatFormatting.GREEN);
    }

    public static Component getDisplayedLocation(double x, double y, double z) {
        String suffixDirection = "";
        if (mc.player != null) {
            int xsgn = (int) MathUtils.sgn(x - mc.player.getX());
            int zsgn = (int) MathUtils.sgn(z - mc.player.getZ());
            suffixDirection = "\n" + MathUtils.getDirectionName(xsgn, zsgn) + " " + "X" + (xsgn >= 0 ? "+" : "-") + "Z"
                    + (zsgn >= 0 ? "+" : "-");
        }
        return Component.literal("[%d,%d,%d]".formatted((int) x, (int) y, (int) z))
                .setStyle(Style.EMPTY
                        .withClickEvent(new ClickEvent.CopyToClipboard("%.2f %.2f %.2f".formatted(x, y, z)))
                        .withHoverEvent(
                                new HoverEvent.ShowText(Component.literal("click to copy coord" + suffixDirection))))
                .withStyle(ChatFormatting.GREEN);
    }

    public static MutableComponent getClickCopyTargetText(String literal) {
        String targetShow = "[%s]".formatted(literal);
        return getClickCopyText(targetShow, literal);
    }

    public static MutableComponent getClickCopyText(String literal, String copy) {
        return Component.literal(literal)
                .setStyle(Style.EMPTY
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal("click to copy text")))
                        .withClickEvent(new ClickEvent.CopyToClipboard(copy)));
    }

    public static ClickEvent getOpenFile(File path) {
        return new ClickEvent.OpenFile(path);
    }

    public static ClickEvent getClickCopyText(String copy) {
        return new ClickEvent.CopyToClipboard(copy);
    }

    public static ClickEvent getRunCommand(String command) {
        return new ClickEvent.RunCommand(command);
    }

    public static ClickEvent getSuggestCommand(String name) {
        return new ClickEvent.SuggestCommand(name);
    }

    public static Component getDisplayedItem(Item item) {
        return item.getName(new ItemStack(item));
    }

    public static Component getDisplayedItem(ItemStack stack) {
        return stack.getHoverName();
    }

    public static MutableComponent concatLineText(List<Component> texts) {
        int size = texts.size();
        MutableComponent text = Component.empty();

        for (int i = 0; i < size; i++) {
            Component text0 = texts.get(i);
            text.append(text0);
            if (i < size - 1) {
                text.append("\n");
            }
        }

        return text;
    }

    public static MutableComponent getHoverShowText(String literal, List<Component> showText) {
        return Component.literal(literal)
                .setStyle(Style.EMPTY.withHoverEvent(new HoverEvent.ShowText(concatLineText(showText))));
    }

    public static HoverEvent getHoverShowText(List<Component> showText) {
        return new HoverEvent.ShowText(concatLineText(showText));
    }

    @Nullable
    public static String parseTranslation(String key) {
        return Language.getInstance().getOrDefault(key, key);
    }

    @Nullable
    public static String parseTranslation(String key, String defaultV) {
        return Language.getInstance().getOrDefault(key, defaultV);
    }

    public static boolean hasTranslation(String key) {
        return Language.getInstance().has(key);
    }

    public static List<Component> parseTooltipsTranslation(String key, String defaultVal) {
        String tooltipValue = Language.getInstance().getOrDefault(key, defaultVal);
        if (tooltipValue == null || tooltipValue.isEmpty()) return List.of();
        String[] splites = tooltipValue.split("\n");
        return Arrays.stream(splites)
                .map(Component::literal)
                .map(Component.class::cast)
                .toList();
    }

    public static String getOrderedTextString(FormattedCharSequence... text) {
        var re = new SimpleOrderedTextVisitor();
        for (var txt : text) {
            txt.accept(re);
        }
        return re.getContent().toString();
    }

    public static MutableComponent copyText(Component text) {
        MutableComponent newLine = MutableComponent.create(text.getContents());
        newLine.setStyle(text.getStyle());
        text.getSiblings().forEach(newLine::append);
        return newLine;
    }

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public static String textToJsonString(Component text) {
        if (text == null) return null;
        try {
            var re = ComponentSerialization.CODEC
                    .encodeStart(ItemStackUtils.registry().createSerializationContext(JsonOps.INSTANCE), text)
                    .getOrThrow(JsonParseException::new);
            return GSON.toJson(re);
        } catch (Throwable e) {
            return null;
        }
    }

    public static Component textFromJsonString(String jsonRaw) {
        try {
            if (jsonRaw == null) return null;
            JsonElement jsonElement = JsonParser.parseString(jsonRaw);
            return jsonElement == null
                    ? null
                    : ComponentSerialization.CODEC
                            .parse(ItemStackUtils.registry().createSerializationContext(JsonOps.INSTANCE), jsonElement)
                            .getOrThrow(JsonParseException::new);
        } catch (Throwable e) {
            return null;
        }
    }

    public static TextBuilder builder() {
        return new TextBuilder();
    }

    //    @ApiMethod
    //    public static TextBuilder asBuilder(Text text) {
    //        var builder =  new TextBuilder()
    //    }

    public static class TextBuilder
            implements FormattedText.StyledContentConsumer<Unit>,
                    FormattedCharSink,
                    FormattedText.ContentConsumer<Unit> {
        Style style = Style.EMPTY;
        MutableComponent empty = Component.empty();
        StringBuilder builder = new StringBuilder();

        public TextBuilder() {}

        public Style currentStyle() {
            return style;
        }

        private void write() {
            if (!builder.isEmpty()) {
                String str = builder.toString();
                builder = new StringBuilder();
                empty.append(Component.literal(str).setStyle(style));
            }
        }

        public TextBuilder withStyle(Style style) {
            if (!builder.isEmpty() && !Objects.equals(style, this.style)) {
                write();
            }
            this.style = style;
            return this;
        }

        public TextBuilder withReset(ChatFormatting color, boolean hasReset) {
            Style previous = this.style;
            Style currentStyle = ((!hasReset ? RESET : EMPTY).withColor(color));
            // currentStyle = (!hasReset ? RESET : EMPTY).withColor(format);
            if (previous.isBold()) {
                currentStyle = currentStyle.withBold(false);
            }
            if (previous.isItalic()) {
                currentStyle = currentStyle.withItalic(false);
            }
            if (previous.isObfuscated()) {
                currentStyle = currentStyle.withObfuscated(false);
            }
            if (previous.isStrikethrough()) {
                currentStyle = currentStyle.withStrikethrough(false);
            }
            if (previous.isUnderlined()) {
                currentStyle = currentStyle.withUnderlined(false);
            }
            return withStyle(currentStyle);
        }

        public TextBuilder withFormat(ChatFormatting format) {
            return withStyle(style.applyFormat(format));
        }

        @Override
        public Optional<Unit> accept(Style style, String asString) {
            withStyle(style).with(asString);
            return Optional.empty();
        }

        @Override
        public Optional<Unit> accept(String asString) {
            with(asString);
            return Optional.empty();
        }

        //#if MC >= 260400
        //$$ @Override
        //$$ public TextBuilder bounded(int limit, Unit terminator) {
        //$$     TextBuilder outer = this;
        //$$     // 两个访问者接口的 default bounded(int, Unit) 擦除后同名同参却返回不相关类型；
        //$$     // 同时实现两者时必须提供协变返回类型的覆盖，并保持各自独立的计数限制。
        //$$     return new TextBuilder() {
        //$$         private int styledCount;
        //$$         private int contentCount;
        //$$         @Override
        //$$         public Optional<Unit> accept(Style style, String asString) {
        //$$             return ++styledCount > limit ? Optional.of(terminator) : outer.accept(style, asString);
        //$$         }
        //$$         @Override
        //$$         public Optional<Unit> accept(String asString) {
        //$$             return ++contentCount > limit ? Optional.of(terminator) : outer.accept(asString);
        //$$         }
        //$$     };
        //$$ }
        //#endif
        @Override
        public boolean accept(int index, Style style, int codePoint) {
            withStyle(style).with(codePoint);
            return true;
        }

        public TextBuilder end() {
            write();
            return this;
        }

        public MutableComponent build() {
            MutableComponent text = empty;
            empty = Component.empty();
            return text;
        }

        public TextBuilder withGlobal(Style parent) {
            empty.setStyle(empty.getStyle().applyTo(parent));
            return this;
        }

        public MutableComponent peek() {
            return empty;
        }

        public TextBuilder withColorString(String value) {
            if (value == null) return this;
            return withLegacy(translateAlternateColorCodes('&', '§', value));
        }

        public TextBuilder withLegacy(String value) {
            if (value == null) return this;
            TextBuilder builder = this;
            Matcher matcher = FORMAT_PATTERN.matcher(value);
            String match = null;
            StringBuilder hexColor = null;
            int currentIndex = 0;
            boolean hasReset = false;
            boolean needsAdd = false;
            find_any:
            while (matcher.find()) {
                int groupId = 0;
                while ((match = matcher.group(++groupId)) == null) {}
                int index = matcher.start(groupId);
                if (index > currentIndex) {
                    builder.with(value.substring(currentIndex, index));
                    needsAdd = false;
                    //                Text addition =
                    //                        Text.literal(value.substring(currentIndex, index)).setStyle(currentStyle);
                    currentIndex = index;
                    // base.append(addition);
                }
                switch (groupId) {
                    case 1:
                        char c = match.toLowerCase(java.util.Locale.ENGLISH).charAt(1);
                        if (c == 'x') {
                            hexColor = new StringBuilder("#");
                        } else if (hexColor != null) {
                            hexColor.append(c);
                            if (hexColor.length() == 7) {
                                builder.withStyle(RESET.withColor(TextColor.parseColor(hexColor.toString())
                                        .result()
                                        .get()));
                                //                            currentStyle =
                                // RESET.withColor(TextColor.parse(hexColor.toString())
                                //                                    .result()
                                //                                    .get());
                                hexColor = null;
                            }
                        } else {
                            ChatFormatting format = formatMap.get(c);
                            if ((format.ordinal() >= 16) && format != ChatFormatting.RESET) {
                                switch (format) {
                                    case BOLD:
                                        builder.withBold(true);
                                        // currentStyle = currentStyle.withBold(Boolean.TRUE);
                                        break;
                                    case ITALIC:
                                        builder.withItalic(true);
                                        // currentStyle = currentStyle.withItalic(Boolean.TRUE);
                                        break;
                                    case STRIKETHROUGH:
                                        builder.withStrikethrough(true);
                                        // currentStyle = currentStyle.withStrikethrough(Boolean.TRUE);
                                        break;
                                    case UNDERLINE:
                                        builder.withUnderline(true);
                                        // currentStyle = currentStyle.withUnderline(Boolean.TRUE);
                                        break;
                                    case OBFUSCATED:
                                        builder.withObfuscated(true);
                                        // currentStyle = currentStyle.withObfuscated(Boolean.TRUE);
                                        break;
                                    default:
                                        throw new AssertionError("Unexpected message format");
                                }
                            } else { // Color resets formatting
                                // Paper start - Improve Legacy Component serialization size
                                builder.withReset(format, hasReset);
                                hasReset = true;
                                // Paper end - Improve Legacy Component serialization size
                            }
                        }
                        needsAdd = true;
                        break;
                    case 2:
                        if (needsAdd) {
                            builder.with(value.substring(currentIndex, index));
                            // Text addition = Text.literal(value.substring(currentIndex, index))
                            //         .setStyle(currentStyle);
                            //                        base.append(addition);
                        }
                        builder.withLine();
                    // ignore \n
                    // return base;
                }
                currentIndex = matcher.end(groupId);
            }
            int len = value.length();
            if (currentIndex < value.length() || needsAdd) {
                builder.with(value.substring(currentIndex, len));
                //            Text addition = Text.literal(value.substring(currentIndex, len)).setStyle(currentStyle);
                //            base.append(addition);
            }
            return this;
        }

        public TextBuilder withText(FormattedText text) {
            //#if MC >= 260400
            //$$ text.visitUnbounded(this, Style.EMPTY);
            //#else
            text.visit(this, Style.EMPTY);
            //#endif
            return this;
        }

        public TextBuilder withText(FormattedText text, Style style) {
            //#if MC >= 260400
            //$$ text.visitUnbounded(this, style);
            //#else
            text.visit(this, style);
            //#endif
            return this;
        }

        public TextBuilder appendText(Component text) {
            end();
            this.empty.append(this.style.isEmpty() ? text : text.copy().withStyle(s -> s.applyTo(this.style)));
            return this;
        }

        public TextBuilder withContent(ComponentContents content) {
            //#if MC >= 260400
            //$$ content.visitUnbounded(this, style.applyTo(Style.EMPTY));
            //#else
            content.visit(this, style.applyTo(Style.EMPTY));
            //#endif
            return this;
        }

        public TextBuilder with(String string) {
            builder.append(string);
            return this;
        }

        // 追加字符
        public TextBuilder with(char c) {
            builder.append(c);
            return this;
        }

        // 追加字符数组
        public TextBuilder with(char[] chars) {
            builder.append(chars);
            return this;
        }

        // 追加字符数组的一部分
        public TextBuilder with(char[] chars, int offset, int len) {
            builder.append(chars, offset, len);
            return this;
        }

        // 追加整数
        public TextBuilder with(int i) {
            builder.append(i);
            return this;
        }

        // 追加长整数
        public TextBuilder with(long l) {
            builder.append(l);
            return this;
        }

        // 追加浮点数
        public TextBuilder with(float f) {
            builder.append(f);
            return this;
        }

        // 追加双精度浮点数
        public TextBuilder with(double d) {
            builder.append(d);
            return this;
        }

        // 追加布尔值
        public TextBuilder with(boolean b) {
            builder.append(b);
            return this;
        }

        // 追加任意 CharSequence（如 String、StringBuilder 等）
        public TextBuilder with(CharSequence cs) {
            builder.append(cs);
            return this;
        }

        // 追加换行符
        public TextBuilder withLine() {
            builder.append('\n');
            return this;
        }

        // 格式化追加（类似于 String.format）
        public TextBuilder withFormat(String format, Object... args) {
            builder.append(String.format(format, args));
            return this;
        }

        // ---- Style 包装方法 ----

        public TextBuilder withColor(@Nullable TextColor color) {
            return withStyle(style.withColor(color));
        }

        public TextBuilder withColor(@Nullable ChatFormatting color) {
            return withStyle(style.withColor(color));
        }

        public TextBuilder withColor(int rgbColor) {
            return withStyle(style.withColor(rgbColor));
        }

        public TextBuilder withBold(@Nullable Boolean bold) {
            return withStyle(style.withBold(bold));
        }

        public TextBuilder withItalic(@Nullable Boolean italic) {
            return withStyle(style.withItalic(italic));
        }

        public TextBuilder withUnderline(@Nullable Boolean underline) {
            return withStyle(style.withUnderlined(underline));
        }

        public TextBuilder withStrikethrough(@Nullable Boolean strikethrough) {
            return withStyle(style.withStrikethrough(strikethrough));
        }

        public TextBuilder withObfuscated(@Nullable Boolean obfuscated) {
            return withStyle(style.withObfuscated(obfuscated));
        }

        public TextBuilder withClickEvent(@Nullable ClickEvent clickEvent) {
            return withStyle(style.withClickEvent(clickEvent));
        }

        public TextBuilder withHoverEvent(@Nullable HoverEvent hoverEvent) {
            return withStyle(style.withHoverEvent(hoverEvent));
        }

        public TextBuilder withInsertion(@Nullable String insertion) {
            return withStyle(style.withInsertion(insertion));
        }

        public TextBuilder withFormatting(ChatFormatting formatting) {
            return withStyle(style.applyFormat(formatting));
        }

        public TextBuilder withExclusiveFormatting(ChatFormatting formatting) {
            return withStyle(style.applyLegacyFormat(formatting));
        }

        public TextBuilder withFormatting(ChatFormatting... formattings) {
            return withStyle(style.applyFormats(formattings));
        }

        public TextBuilder withParent(Style parent) {
            return withStyle(style.applyTo(parent));
        }
    }
}
