"""Train and evaluate the local Sarala classifier on the TrashNet archive."""
import argparse
import hashlib
import io
import json
from pathlib import Path, PurePosixPath
import shutil
import zipfile

from ai_edge_litert.interpreter import Interpreter
import numpy as np
from PIL import Image, ImageOps

SIZE = 224
LABELS = ("cardboard", "glass", "metal", "paper", "plastic", "trash")
DATA_SHA256 = "0bf472790f8b20e5c950d5b5012a9d38af0d3392efd65f8ce171334fc16b07c2"
MODEL_SHA256 = "16bc1c4fa541cef382b37f204458882862468638c7ccae7f8cb6b249e4788394"
MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32)


def checked_path(path, expected_sha256):
    with path.open("rb") as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != expected_sha256:
            raise ValueError(f"Unexpected checksum for {path}")
    return path


def split_archive(archive):
    rng = np.random.default_rng(42)
    splits = {"train": [], "validation": [], "test": []}
    for label_index, label in enumerate(LABELS):
        names = sorted(
            name for name in archive.namelist()
            if PurePosixPath(name).parent == PurePosixPath("dataset-resized", label)
            and name.lower().endswith(".jpg")
        )
        if not names:
            raise ValueError(f"No images for {label}")
        shuffled = rng.permutation(names).tolist()
        held_out = round(len(names) * 0.15)
        splits["test"].extend((name, label_index) for name in shuffled[:held_out])
        splits["validation"].extend(
            (name, label_index) for name in shuffled[held_out:2 * held_out]
        )
        splits["train"].extend((name, label_index) for name in shuffled[2 * held_out:])
    return splits


def image_tensor(archive, name):
    with Image.open(io.BytesIO(archive.read(name))) as source:
        image = ImageOps.fit(source.convert("RGB"), (SIZE, SIZE), Image.Resampling.BILINEAR)
        rgb = np.asarray(image, dtype=np.float32) / 255.0
    return np.ascontiguousarray(((rgb - MEAN) / STD).transpose(2, 0, 1)[None])


def features(archive, split, model, mirror=False):
    input_spec = model.get_input_details()[0]
    output_spec = model.get_output_details()[0]
    assert tuple(input_spec["shape"]) == (1, 3, SIZE, SIZE)
    assert tuple(output_spec["shape"]) == (1, 1000)
    assert input_spec["dtype"] == output_spec["dtype"] == np.float32
    vectors, labels = [], []
    for index, (name, label) in enumerate(split, 1):
        tensor = image_tensor(archive, name)
        if mirror:
            tensor = np.ascontiguousarray(tensor[..., ::-1])
        model.set_tensor(input_spec["index"], tensor)
        model.invoke()
        vectors.append(model.get_tensor(output_spec["index"])[0])
        labels.append(label)
        if index % 250 == 0:
            print(f"  {index}/{len(split)}", flush=True)
    return np.asarray(vectors, dtype=np.float64), np.asarray(labels)


def probabilities(logits):
    exponentials = np.exp(logits - logits.max(axis=1, keepdims=True))
    return exponentials / exponentials.sum(axis=1, keepdims=True)


def fit_head(x_train, y_train, x_val, y_val):
    mean = x_train.mean(axis=0)
    scale = np.maximum(x_train.std(axis=0), 1e-5)
    train = (x_train - mean) / scale
    validation = (x_val - mean) / scale
    targets = np.eye(len(LABELS))[y_train]
    sample_scale = len(y_train) / (len(LABELS) * np.bincount(y_train)[y_train])
    rng = np.random.default_rng(42)
    weights = np.zeros((x_train.shape[1], len(LABELS)))
    bias = np.zeros(len(LABELS))
    best_loss = np.inf
    best = (weights.copy(), bias.copy())
    for epoch in range(80):
        order = rng.permutation(len(train))
        learning_rate = 0.12 / (1 + epoch * 0.1)
        for start in range(0, len(order), 64):
            batch = order[start:start + 64]
            batch_x = train[batch]
            residual = (probabilities(batch_x @ weights + bias) - targets[batch])
            residual *= sample_scale[batch, None] / len(batch)
            weights -= learning_rate * (batch_x.T @ residual + 0.012 * weights)
            bias -= learning_rate * residual.sum(axis=0)
        scores = probabilities(validation @ weights + bias)
        loss = -np.log(np.maximum(scores[np.arange(len(y_val)), y_val], 1e-10)).mean()
        if loss < best_loss:
            best_loss = loss
            best = (weights.copy(), bias.copy())
    weights, bias = best
    folded_weights = weights / scale[:, None]
    return folded_weights, bias - mean @ folded_weights


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dataset", type=Path, help="TrashNet dataset-resized.zip")
    parser.add_argument("backbone", type=Path, help="EfficientNet-B0 weight-only LiteRT model")
    parser.add_argument("--project", type=Path, default=Path(__file__).resolve().parents[1])
    args = parser.parse_args()

    checked_path(args.backbone, MODEL_SHA256)
    model = Interpreter(model_path=str(args.backbone), num_threads=4)
    model.allocate_tensors()
    assets = args.project / "app/src/main/assets"
    with zipfile.ZipFile(checked_path(args.dataset, DATA_SHA256)) as archive:
        splits = split_archive(archive)
        print("Extracting training features", flush=True)
        x_train, y_train = features(archive, splits["train"], model)
        print("Extracting mirrored training features", flush=True)
        x_mirror, y_mirror = features(archive, splits["train"], model, mirror=True)
        print("Extracting validation features", flush=True)
        x_val, y_val = features(archive, splits["validation"], model)
        weights, bias = fit_head(
            np.concatenate((x_train, x_mirror)), np.concatenate((y_train, y_mirror)), x_val, y_val,
        )
        parameters = np.column_stack((bias, weights.T)).astype(">f4").tobytes()
        deployed = np.frombuffer(parameters, dtype=">f4").reshape(len(LABELS), -1)

        print("Evaluating the deployed model and head", flush=True)
        x_test, y_test = features(archive, splits["test"], model)
        scores = probabilities(x_test @ deployed[:, 1:].T + deployed[:, 0])
        predictions = scores.argmax(axis=1)
        confusion = np.zeros((len(LABELS), len(LABELS)), dtype=int)
        np.add.at(confusion, (y_test, predictions), 1)
        ranked = np.sort(scores, axis=1)
        confident = (ranked[:, -1] >= 0.60) & (ranked[:, -1] - ranked[:, -2] >= 0.15)
        plastic = LABELS.index("plastic")
        demo = int(np.argmax(np.where(y_test == plastic, scores[:, plastic], -1)))
        demo_name = splits["test"][demo][0]
        metrics = {
            "labels": LABELS,
            "split": {name: len(items) for name, items in splits.items()},
            "accuracy": float((y_test == predictions).mean()),
            "confusion_matrix": confusion.tolist(),
            "confident_predictions": int(confident.sum()),
            "confident_correct": int((confident & (y_test == predictions)).sum()),
            "model_sha256": MODEL_SHA256,
            "head_sha256": hashlib.sha256(parameters).hexdigest(),
            "demo_source": demo_name,
            "demo_probabilities": scores[demo].tolist(),
        }
        bundled_backbone = assets / "sarala.tflite"
        if args.backbone.resolve() != bundled_backbone.resolve():
            shutil.copyfile(args.backbone, bundled_backbone)
        (assets / "head.bin").write_bytes(parameters)
        (assets / "demo.jpg").write_bytes(archive.read(demo_name))
        (assets / "labels.txt").write_text("\n".join(LABELS) + "\n", encoding="utf-8")
        (args.project / "tools/metrics.json").write_text(json.dumps(metrics, indent=2) + "\n")
        print(json.dumps(metrics, indent=2), flush=True)


if __name__ == "__main__":
    main()
