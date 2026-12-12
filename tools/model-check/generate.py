"""Has llama.cpp (Skyr's pinned version, built by the workflow) write each model's answer to its prompt in prompts/:
the same prompt, format and sampling Skyr uses on the phone (made from NotesWriter and ChatFormat). Prints each answer
and how fast the model read the prompt and wrote, to compare the notes models on one meeting. Each model file is
deleted once used: they don't all fit on the runner's disk at once."""
import glob, json, os, re, subprocess, sys, time, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
DIR = os.environ.get("MODELS_DIR", "/tmp/models")


def main(binary, only):
    os.makedirs(DIR, exist_ok=True)
    for path in sorted(glob.glob(os.path.join(HERE, "prompts", "*.json"))):
        model_key = os.path.basename(path)[:-5]
        if only and model_key not in only:
            continue
        p = json.load(open(path))
        model = os.path.join(DIR, p["file"])
        if not os.path.exists(model):
            urllib.request.urlretrieve(p["url"], model + ".part")
            os.replace(model + ".part", model)
        for run in p["runs"]:
            key = f"{model_key} {run['name']}"
            prompt_file = "/tmp/prompt.txt"
            open(prompt_file, "w").write(run["prompt"])
            args = [binary, "-m", model, "-f", prompt_file, "-n", str(run["n_predict"]), "-c", "16384", "-t", "4",
                    "--temp", str(p["temperature"]), "--top-p", str(p["top_p"]), "--top-k", str(p["top_k"]),
                    "--min-p", str(p["min_p"]), "--repeat-last-n", str(p["repeat_last_n"]),
                    "--repeat-penalty", str(p["repeat_penalty"]), "--presence-penalty", str(p["presence_penalty"]),
                    "-s", "42", "-no-cnv", "--no-display-prompt"]
            started = time.time()
            done = subprocess.run(args, capture_output=True, text=True)
            took = time.time() - started
            print(f"ANSWER {key}\n{done.stdout.strip()}\nEND ANSWER", flush=True)
            log = done.stderr
            reading = re.search(r"prompt eval time =\s*([\d.]+) ms /\s*(\d+) tokens.*?([\d.]+) tokens per second", log)
            writing = re.search(r"\n[^\n]*\beval time =\s*([\d.]+) ms /\s*(\d+) runs.*?([\d.]+) tokens per second", log)
            print("TIMING " + json.dumps({
                "model": key, "seconds": round(took, 1),
                "prompt_tokens": int(reading.group(2)) if reading else None,
                "read_tps": float(reading.group(3)) if reading else None,
                "written_tokens": int(writing.group(2)) if writing else None,
                "write_tps": float(writing.group(3)) if writing else None,
                "exit": done.returncode,
            }), flush=True)
            if done.returncode != 0:
                print(log[-3000:], flush=True)
        os.remove(model)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])  # then, optionally, the prompt files to run (without .json)
