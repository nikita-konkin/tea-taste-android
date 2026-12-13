import json

from common import KINDS, PROMPT, ROOT, SEP, SYSTEM, paths, read, write


def literal(text):
    return json.dumps(text, ensure_ascii=False)


def value(text):
    return literal(literal(text))


def trie_rules(vocabulary, name):
    tree = {}
    for path in vocabulary:
        node = tree
        for part in path.split(SEP):
            node = node.setdefault(part, {})
    rules = [f'{name}-path ::= {literal(chr(34))} {name}-tree {literal(chr(34))}']
    count = 0

    def branch(node, rule):
        nonlocal count
        choices = []
        for part, children in node.items():
            text = literal(part)[1:-1]
            choice = literal(text)
            if children:
                count += 1
                sub = f"{name}-{count}"
                branch(children, sub)
                choice += f" ({literal(SEP)} {sub})?"
            choices.append(choice)
        rules.append(f"{rule} ::= " + " | ".join(choices))

    branch(tree, name + "-tree")
    return rules


def system_prompt(server):
    prompt, marker, _ = server.partition("\nСПРАВОЧНИК АРОМАТОВ")
    if not marker:
        raise ValueError("Server dictionary section changed")
    numbers = prompt.split("\n- «пять с половиной", 1)[1].split("\n\nЧисла легко", 1)[0]
    enums = prompt.split("\nВИДЫ ЧАЯ", 1)[1]
    labels = []
    for group, field in zip(enums.split("\n\n")[:3], ("type", "teaware", "brewingtype"), strict=True):
        values = [line[2:] for line in group.splitlines() if line.startswith("- ")]
        if not values:
            raise ValueError(f"Server {field} options changed")
        labels.append(field + ": " + "; ".join(values))
    return """Ты заполняешь дневник чайной дегустации по расшифровке. Верни один JSON-объект по запрошенным полям. Заполняй только сказанное, остальное null. Игнорируй постороннее. Исправляй явные ошибки распознавания: «Шэньпээр» → «Шэн пуэр», «грачит» → «горчит».

Пролив: number строго из пометки пользователя; time в секундах, rating от 1 до 10, только если названы. В description кратко передай впечатление словами говорящего. Предыдущих проливов в контексте нет. Сухой лист: number 0; aromas и description только о сухом листе до заваривания.

Ароматы и вкусы указывай путями из грамматики через « → ». Выбирай самый точный путь, например «Древесный → Дуб → Дубовая кора» или «Травяной → Мята». Не дублируй родителя, не используй «Другое». Если подходящего пути нет, обязательно сохрани оттенок словами в description.

Шапка: description только об общем впечатлении из [О чае] или из прямого итога. Не пересказывай отдельные проливы. Если запись о чае, isTeaTasting: true, topic: null. Если она посторонняя, isTeaTasting: false, краткий topic, остальные поля null. nameRU — название с этикетки или слова после «название», «называется», даже если необычные. type заполняй отдельно. country — страна, при необходимости выведи её из региона. water — какая вода, shop — продавец.

Числа бывают словами или цифрами:
- «пять с половиной""" + numbers + """
- weight — граммы сухого листа для дегустации; volume — миллилитры воды на пролив, не объём посуды; temperature — температура воды; price — вся покупка в рублях, при необходимости умножь цену за грамм на вес пачки.

Для type, teaware и brewingtype копируй полную строку, включая скобки. «Шпу», «шу пу», «шэн пу эр» — пуэр; «улон» — улун; «гайв», «гайване» — гайвань; «гунфу» — проливы. Если нет похожего варианта, верни слова говорящего.
""" + "\n".join(labels)


def generate():
    extract = read(ROOT / "data/extractForm.json")
    descriptors = read(ROOT / "data/descriptors.json")
    header = extract["schema"]["properties"]
    brewing = header["brewings"]["items"]["properties"]
    schemas = {
        "dryLeaf": {"number": {"type": "integer"},
                    "description": header["dryAromaDescription"], "aromas": header["dryAroma"]},
        "brewing": {**brewing, "number": {"type": "integer"}},
        "header": {k: v for k, v in header.items()
                   if k not in ("dryAroma", "dryAromaDescription", "brewings")},
    }
    write(ROOT / "data/noteFields.json",
          {kind: {k: v.get("description", "") for k, v in fields.items()}
           for kind, fields in schemas.items()})
    (ROOT / SYSTEM).write_text(system_prompt(extract["system"]), encoding="utf-8", newline="\n")
    lex = [
        r'ws ::= [ \t\n\r]*',
        r'string ::= "\"" ([^"\\\x00-\x1f] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""',
        r'number ::= "-"? ("0" | [1-9] [0-9]*) ("." [0-9]+)?',
        'boolean ::= "true" | "false"',
    ]
    for kind in KINDS:
        fields = []
        extra = []
        for key, prop in schemas[kind].items():
            type_ = prop["type"]
            if key == "number":
                rule = '"0"' if kind == "dryLeaf" else '[1-9] [0-9]*'
            elif type_[0] == "array":
                path_rule = key + "-path"
                rule = f'("[" ws ({path_rule} (ws "," ws {path_rule})*)? ws "]" | "null")'
                extra.extend(trie_rules(paths(descriptors[key]), key))
            else:
                rule = f'({type_[0]} | "null")'
            fields.append(f'{value(key)} ws ":" ws {rule}')
        root = 'root ::= "{" ws ' + ' ws "," ws '.join(fields) + ' ws "}" ws'
        (ROOT / PROMPT[kind]["grammar"]).write_text(
            "\n".join([root, *lex, *extra]) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    generate()
