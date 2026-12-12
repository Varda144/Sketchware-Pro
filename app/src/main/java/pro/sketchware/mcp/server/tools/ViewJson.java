package pro.sketchware.mcp.server.tools;

import com.besome.sketch.beans.LayoutBean;
import com.besome.sketch.beans.TextBean;
import com.besome.sketch.beans.ViewBean;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Flat JSON representation of a {@link ViewBean} plus the inverse property
 * mapping shared by the view design tools.
 *
 * <p>Only the design-time fields of a view are exposed: identity/parenting,
 * layout attributes and text attributes. Runtime-only members such as
 * {@code classInfo} are never serialized.</p>
 */
final class ViewJson {

    /** Canonical (snake_case) property keys accepted by the write tools. */
    private static final String[] ALLOWED_KEYS = {
            "width", "height", "orientation", "gravity", "layout_gravity",
            "margin_left", "margin_top", "margin_right", "margin_bottom",
            "padding_left", "padding_top", "padding_right", "padding_bottom",
            "weight", "weight_sum", "background_color", "background_resource",
            "background_res_color",
            "text", "hint", "text_color", "text_size", "text_style", "input_type",
            "ime_option", "single_line", "line"
    };

    /** camelCase alias -> canonical key. */
    private static final Map<String, String> ALIASES = new LinkedHashMap<>();

    static {
        for (String key : ALLOWED_KEYS) {
            int underscore = key.indexOf('_');
            if (underscore < 0) {
                continue;
            }
            StringBuilder camelCase = new StringBuilder(key.length());
            boolean uppercaseNext = false;
            for (int i = 0; i < key.length(); i++) {
                char c = key.charAt(i);
                if (c == '_') {
                    uppercaseNext = true;
                } else {
                    camelCase.append(uppercaseNext ? Character.toUpperCase(c) : c);
                    uppercaseNext = false;
                }
            }
            ALIASES.put(camelCase.toString(), key);
        }
    }

    static JsonObject serialize(ViewBean bean) {
        JsonObject json = new JsonObject();
        json.addProperty("id", bean.id);
        json.addProperty("type", bean.type);
        json.addProperty("type_name", ViewBean.getViewTypeName(bean.type));
        json.addProperty("parent", bean.parent);
        json.addProperty("parent_type", bean.parentType);
        json.addProperty("index", bean.index);

        LayoutBean layout = bean.layout;
        if (layout != null) {
            json.addProperty("width", layout.width);
            json.addProperty("height", layout.height);
            json.addProperty("orientation", layout.orientation);
            json.addProperty("gravity", layout.gravity);
            json.addProperty("layout_gravity", layout.layoutGravity);
            json.addProperty("margin_left", layout.marginLeft);
            json.addProperty("margin_top", layout.marginTop);
            json.addProperty("margin_right", layout.marginRight);
            json.addProperty("margin_bottom", layout.marginBottom);
            json.addProperty("padding_left", layout.paddingLeft);
            json.addProperty("padding_top", layout.paddingTop);
            json.addProperty("padding_right", layout.paddingRight);
            json.addProperty("padding_bottom", layout.paddingBottom);
            json.addProperty("weight", layout.weight);
            json.addProperty("weight_sum", layout.weightSum);
            json.addProperty("background_color", layout.backgroundColor);
            json.addProperty("background_resource", layout.backgroundResource);
            json.addProperty("background_res_color", layout.backgroundResColor);
        }

        TextBean text = bean.text;
        if (text != null) {
            json.addProperty("text", text.text);
            json.addProperty("hint", text.hint);
            json.addProperty("text_color", text.textColor);
            json.addProperty("text_size", text.textSize);
            json.addProperty("text_style", text.textType);
            json.addProperty("input_type", text.inputType);
            json.addProperty("ime_option", text.imeOption);
            json.addProperty("single_line", text.singleLine);
            json.addProperty("line", text.line);
        }
        return json;
    }

    /** Applies every provided property, rejecting unknown keys. */
    static void apply(ViewBean bean, JsonObject properties) {
        for (Map.Entry<String, JsonElement> entry : properties.entrySet()) {
            applyProperty(bean, canonical(entry.getKey()), entry.getValue());
        }
    }

    /**
     * Resolves a view type from a JSON value: a type name such as
     * {@code TextView} or a numeric type id.
     */
    static int parseType(JsonElement value) {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) {
            throw new IllegalArgumentException(
                    "Argument 'type' must be a view type name or an integer type id");
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        int type;
        if (primitive.isNumber()) {
            type = primitive.getAsInt();
        } else {
            String raw = primitive.getAsString().trim();
            if (raw.isEmpty()) {
                throw new IllegalArgumentException("Argument 'type' must not be empty");
            }
            try {
                type = Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                type = ViewBean.getViewTypeByTypeName(raw);
                String resolved = ViewBean.getViewTypeName(type);
                if (!resolved.equals(raw)) {
                    throw new IllegalArgumentException("Unknown view type '" + raw + "'");
                }
                return type;
            }
        }
        if (ViewBean.getViewTypeName(type).isEmpty()) {
            throw new IllegalArgumentException("Unknown view type id " + type);
        }
        return type;
    }

    private static String canonical(String key) {
        if (key == null) {
            throw new IllegalArgumentException("Property name must not be null");
        }
        String trimmed = key.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Property name must not be empty");
        }
        String alias = ALIASES.get(trimmed);
        return alias == null ? trimmed : alias;
    }

    private static void applyProperty(ViewBean bean, String key, JsonElement value) {
        LayoutBean layout = layoutOf(bean);
        TextBean text = textOf(bean);
        switch (key) {
            case "width" -> layout.width = sizeValue(value, key);
            case "height" -> layout.height = sizeValue(value, key);
            case "orientation" -> layout.orientation = orientationValue(value, key);
            case "gravity" -> layout.gravity = intValue(value, key);
            case "layout_gravity" -> layout.layoutGravity = intValue(value, key);
            case "margin_left" -> layout.marginLeft = intValue(value, key);
            case "margin_top" -> layout.marginTop = intValue(value, key);
            case "margin_right" -> layout.marginRight = intValue(value, key);
            case "margin_bottom" -> layout.marginBottom = intValue(value, key);
            case "padding_left" -> layout.paddingLeft = intValue(value, key);
            case "padding_top" -> layout.paddingTop = intValue(value, key);
            case "padding_right" -> layout.paddingRight = intValue(value, key);
            case "padding_bottom" -> layout.paddingBottom = intValue(value, key);
            case "weight" -> layout.weight = intValue(value, key);
            case "weight_sum" -> layout.weightSum = intValue(value, key);
            case "background_color" -> layout.backgroundColor = colorValue(value, key);
            case "background_resource" -> layout.backgroundResource = stringValue(value, key, null);
            case "background_res_color" -> layout.backgroundResColor = stringValue(value, key, null);
            case "text" -> text.text = stringValue(value, key, "");
            case "hint" -> text.hint = stringValue(value, key, "");
            case "text_color" -> text.textColor = colorValue(value, key);
            case "text_size" -> text.textSize = intValue(value, key);
            case "text_style" -> text.textType = textStyleValue(value, key);
            case "input_type" -> text.inputType = intValue(value, key);
            case "ime_option" -> text.imeOption = intValue(value, key);
            case "single_line" -> text.singleLine = singleLineValue(value, key);
            case "line" -> text.line = intValue(value, key);
            default -> throw new IllegalArgumentException(
                    "Unknown view property '" + key + "'. Allowed properties: " + allowedKeys());
        }
    }

    static String allowedKeys() {
        return String.join(", ", ALLOWED_KEYS);
    }

    private static LayoutBean layoutOf(ViewBean bean) {
        if (bean.layout == null) {
            bean.layout = new LayoutBean();
        }
        return bean.layout;
    }

    private static TextBean textOf(ViewBean bean) {
        if (bean.text == null) {
            bean.text = new TextBean();
        }
        return bean.text;
    }

    private static int intValue(JsonElement value, String key) {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) {
            throw new IllegalArgumentException("Property '" + key + "' must be an integer");
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (primitive.isNumber()) {
            return primitive.getAsInt();
        }
        if (primitive.isString()) {
            String raw = primitive.getAsString().trim();
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Property '" + key + "' must be an integer, got '" + raw + "'");
            }
        }
        throw new IllegalArgumentException("Property '" + key + "' must be an integer");
    }

    private static int sizeValue(JsonElement value, String key) {
        String raw = lowerString(value);
        if (raw != null) {
            switch (raw) {
                case "match_parent":
                case "fill_parent":
                    return LayoutBean.LAYOUT_MATCH_PARENT;
                case "wrap_content":
                    return LayoutBean.LAYOUT_WRAP_CONTENT;
                default:
                    break;
            }
        }
        return intValue(value, key);
    }

    private static int orientationValue(JsonElement value, String key) {
        String raw = lowerString(value);
        if (raw != null) {
            switch (raw) {
                case "vertical":
                    return LayoutBean.ORIENTATION_VERTICAL;
                case "horizontal":
                    return LayoutBean.ORIENTATION_HORIZONTAL;
                case "none":
                    return LayoutBean.ORIENTATION_NONE;
                default:
                    break;
            }
        }
        return intValue(value, key);
    }

    private static int colorValue(JsonElement value, String key) {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) {
            throw new IllegalArgumentException(
                    "Property '" + key + "' must be a color (#RRGGBB, #AARRGGBB) or an integer");
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (primitive.isNumber()) {
            return primitive.getAsInt();
        }
        if (!primitive.isString()) {
            throw new IllegalArgumentException(
                    "Property '" + key + "' must be a color (#RRGGBB, #AARRGGBB) or an integer");
        }
        String raw = primitive.getAsString().trim();
        if (raw.startsWith("#")) {
            String hex = raw.substring(1);
            try {
                if (hex.length() == 6) {
                    return (int) (0xFF000000L | Long.parseLong(hex, 16));
                }
                if (hex.length() == 8) {
                    return (int) Long.parseLong(hex, 16);
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Property '" + key + "' has an invalid color '" + raw + "'");
            }
            throw new IllegalArgumentException(
                    "Property '" + key + "' has an invalid color '" + raw
                            + "' (expected #RRGGBB or #AARRGGBB)");
        }
        try {
            return (int) Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Property '" + key + "' has an invalid color '" + raw + "'");
        }
    }

    private static int textStyleValue(JsonElement value, String key) {
        String raw = lowerString(value);
        if (raw != null) {
            switch (raw) {
                case "normal":
                    return TextBean.TEXT_TYPE_NORMAL;
                case "bold":
                    return TextBean.TEXT_TYPE_BOLD;
                case "italic":
                    return TextBean.TEXT_TYPE_ITALIC;
                case "bolditalic":
                case "bold_italic":
                case "bold-italic":
                    return TextBean.TEXT_TYPE_BOLDITALIC;
                default:
                    break;
            }
        }
        return intValue(value, key);
    }

    private static int singleLineValue(JsonElement value, String key) {
        if (value != null && value.isJsonPrimitive()) {
            JsonPrimitive primitive = value.getAsJsonPrimitive();
            if (primitive.isBoolean()) {
                return primitive.getAsBoolean() ? 1 : 0;
            }
            if (primitive.isString()) {
                String raw = primitive.getAsString().trim();
                if ("true".equalsIgnoreCase(raw)) {
                    return 1;
                }
                if ("false".equalsIgnoreCase(raw)) {
                    return 0;
                }
            }
        }
        return intValue(value, key);
    }

    private static String stringValue(JsonElement value, String key, String fallback) {
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonPrimitive()) {
            throw new IllegalArgumentException("Property '" + key + "' must be a string");
        }
        return value.getAsString();
    }

    /** Returns the value as a lowercase string when it is a JSON string, else null. */
    private static String lowerString(JsonElement value) {
        if (value == null || value.isJsonNull() || !value.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        return primitive.isString() ? primitive.getAsString().trim().toLowerCase(Locale.US) : null;
    }

    private ViewJson() {
    }
}
