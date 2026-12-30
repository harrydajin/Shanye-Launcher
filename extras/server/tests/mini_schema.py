"""极简 JSON Schema 校验器（stdlib），覆盖协议 Schema 用到的关键字，便于无依赖运行测试。"""
import re


class SchemaError(AssertionError):
    pass


def _resolve(ref, root):
    if not ref.startswith("#/"):
        raise SchemaError("unsupported $ref: %s" % ref)
    node = root
    for part in ref[2:].split("/"):
        part = part.replace("~1", "/").replace("~0", "~")
        node = node[part]
    return node


def _type_ok(value, expected):
    if expected == "object":
        return isinstance(value, dict)
    if expected == "array":
        return isinstance(value, list)
    if expected == "string":
        return isinstance(value, str)
    if expected == "integer":
        return isinstance(value, int) and not isinstance(value, bool)
    if expected == "number":
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    if expected == "boolean":
        return isinstance(value, bool)
    if expected == "null":
        return value is None
    return True


def validate(instance, schema, root=None, path="$"):
    root = root if root is not None else schema
    if "$ref" in schema:
        return validate(instance, _resolve(schema["$ref"], root), root, path)

    if "oneOf" in schema:
        passed = 0
        errors = []
        for sub in schema["oneOf"]:
            try:
                validate(instance, sub, root, path)
                passed += 1
            except SchemaError as exc:
                errors.append(str(exc))
        if passed != 1:
            raise SchemaError("%s: expected exactly one oneOf branch, got %d (%s)"
                              % (path, passed, "; ".join(errors[:3])))

    if "anyOf" in schema:
        for sub in schema["anyOf"]:
            try:
                validate(instance, sub, root, path)
                break
            except SchemaError:
                pass
        else:
            raise SchemaError("%s: no anyOf branch matched" % path)

    if "const" in schema and instance != schema["const"]:
        raise SchemaError("%s: expected const %r, got %r" % (path, schema["const"], instance))
    if "enum" in schema and instance not in schema["enum"]:
        raise SchemaError("%s: value %r not in enum %r" % (path, instance, schema["enum"]))

    expected = schema.get("type")
    if expected and not _type_ok(instance, expected):
        raise SchemaError("%s: expected type %s, got %s" % (path, expected, type(instance).__name__))

    if isinstance(instance, dict):
        for key in schema.get("required", []):
            if key not in instance:
                raise SchemaError("%s: missing required property %r" % (path, key))
        props = schema.get("properties", {})
        for key, value in instance.items():
            if key in props:
                validate(value, props[key], root, "%s.%s" % (path, key))
            elif schema.get("additionalProperties") is False:
                raise SchemaError("%s: unexpected property %r" % (path, key))
    elif isinstance(instance, list):
        if "maxItems" in schema and len(instance) > schema["maxItems"]:
            raise SchemaError("%s: too many items (%d > %d)" % (path, len(instance), schema["maxItems"]))
        if "minItems" in schema and len(instance) < schema["minItems"]:
            raise SchemaError("%s: too few items" % path)
        if "items" in schema:
            for i, item in enumerate(instance):
                validate(item, schema["items"], root, "%s[%d]" % (path, i))
    elif isinstance(instance, str):
        if "minLength" in schema and len(instance) < schema["minLength"]:
            raise SchemaError("%s: string too short" % path)
        if "maxLength" in schema and len(instance) > schema["maxLength"]:
            raise SchemaError("%s: string too long" % path)
        if "pattern" in schema and not re.search(schema["pattern"], instance):
            raise SchemaError("%s: string does not match pattern %r" % (path, schema["pattern"]))
    elif isinstance(instance, (int, float)) and not isinstance(instance, bool):
        if "minimum" in schema and instance < schema["minimum"]:
            raise SchemaError("%s: below minimum" % path)
        if "maximum" in schema and instance > schema["maximum"]:
            raise SchemaError("%s: above maximum" % path)
    return True